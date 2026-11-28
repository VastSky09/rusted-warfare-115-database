"""Launch the adapter with a user's lawful PC1.15 runtime in a new local directory."""
from __future__ import annotations
import argparse
import hashlib
import http.client
import importlib.util
import json
import math
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import uuid

HERE=Path(__file__).resolve().parent
JAR_SHA="8a550a37e2d8a5430866090d4e7d5892f9010b47f52a5a09350fc66c620deec9"
EXPORTS=["--add-exports","java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED",
         "--add-exports","java.base/jdk.internal.org.objectweb.asm.commons=ALL-UNNAMED"]
SOURCES=("LocalAgentHost","NativeObserverAgent","NativeCommandChannel","NativeActionChannel",
         "NativeCommandLifecycleObserver","NativeCommandLifecycleHooks","NativeFullEngineObservation",
         "NativePlayerProjection","NativeObserverHistory","NativeAgentDispatcher","NativeAgentProtocol",
         "NativeAgentApi","NativeAgentJson","NativeAgentRequestStore","NativeEngineTrace",
         "NativeFullEngineSession","NativeAgentHttpService")
RUNTIME_DIRECTORIES=("assets","libs","res")

def schema_directory():
    # Public layout keeps one copy beside client.py.
    for directory in (HERE.parent,HERE/"schemas"):
        if all((directory/f"agent-api-{v}.json").is_file() for v in ("0.1.0","0.2.0")):return directory
    raise ValueError("both_api_schemas_required_beside_host_or_in_schemas")

def sha(path):
    h=hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda:stream.read(1024*1024),b""):h.update(chunk)
    return h.hexdigest()

def checked_game(path):
    path=Path(path).resolve()
    if not path.is_dir() or not (path/"game-lib.jar").is_file():raise ValueError("game_root_required")
    if sha(path/"game-lib.jar")!=JAR_SHA:raise ValueError("unsupported_game_jar_sha256")
    if any(not (path/name).is_dir() for name in RUNTIME_DIRECTORIES):raise ValueError("assets_libs_res_required")
    return path

def isolate(game,work):
    game=Path(game).resolve()
    work=Path(work).resolve()
    if work.exists():raise ValueError("work_directory_must_not_exist")
    if work==game or game in work.parents:raise ValueError("work_directory_must_be_outside_game_root")
    work.mkdir(parents=True,exist_ok=False)
    run=work/"runtime";run.mkdir();(work/"control").mkdir();(work/"classes").mkdir()
    shutil.copyfile(game/"game-lib.jar",run/"game-lib.jar")
    for name in RUNTIME_DIRECTORIES:shutil.copytree(game/name,run/name)
    # Only named program dependencies enter the new runtime.
    return run

def compile_host(run,work):
    cp=str(run/"game-lib.jar")+os.pathsep+str(run/"libs"/"*")
    with (work/"compile.log").open("wb") as log:
        subprocess.run(["javac",*EXPORTS,"-encoding","UTF-8","-cp",cp,"-d",str(work/"classes"),
                        *[str(HERE/"src"/(name+".java")) for name in SOURCES]],stdout=log,stderr=subprocess.STDOUT,check=True)
    manifest=work/"observer.mf";manifest.write_text("Manifest-Version: 1.0\nPremain-Class: NativeObserverAgent\n\n",encoding="ascii")
    subprocess.run(["jar","cfm",str(work/"observer.jar"),str(manifest),"-C",str(work/"classes"),"."],check=True,capture_output=True)
    return str(work/"classes")+os.pathsep+cp

def wait_ready(control,process,seconds=45):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        if (control/"ready.json").exists():return json.loads((control/"ready.json").read_text(encoding="utf-8"))
        if process.poll() is not None:raise RuntimeError("host_exited_before_ready; inspect local server.log")
        time.sleep(.05)
    raise RuntimeError("host_ready_timeout")

def sdk_client(path,url,token):
    spec=importlib.util.spec_from_file_location("public_host_smoke_sdk",Path(path).resolve())
    if spec is None or spec.loader is None:raise ValueError("sdk_client_py_required")
    module=importlib.util.module_from_spec(spec);sys.modules[spec.name]=module;spec.loader.exec_module(module)
    if module.SDK_VERSION!="0.2.0":raise ValueError("sdk_0_2_0_required")
    return module.Client(url,token),module

def legacy_get(url,token,path):
    from urllib.parse import urlsplit
    endpoint=urlsplit(url);connection=http.client.HTTPConnection("127.0.0.1",endpoint.port,timeout=3)
    try:
        connection.request("GET",path,headers={"Authorization":"Bearer "+token})
        response=connection.getresponse();return response.status,json.loads(response.read())
    finally:connection.close()

def smoke(sdk,info,tokens,control,process):
    client,module=sdk_client(sdk,info["url"],tokens[0]);world=client.world();view=client.observe();schema=client.schema()
    if world.status!=200 or world.data.get("apiVersion")!="0.2.0" or view.status!=200 or schema.data.get("apiVersion")!="0.2.0":raise RuntimeError("version_or_observation_failed")
    if len(view.data.get("ownedUnits",[]))!=2:raise RuntimeError("unexpected_natural_player_projection")
    old_world=legacy_get(info["url"],tokens[0],"/v1/world");old_schema=legacy_get(info["url"],tokens[0],"/v1/schema")
    if old_world[1].get("apiVersion")!="0.1.0" or old_schema[1].get("apiVersion")!="0.1.0":raise RuntimeError("legacy_negotiation_failed")
    actor=next(u for u in view.data["ownedUnits"] if u["type"]=="builder")
    menu=client.actions(actor["id"])
    if menu.status!=200:raise RuntimeError("dynamic_actions_failed")
    target={"x":actor["x"]+60,"y":actor["y"]}
    prepared=module.Client.prepare("commands",{"worldEpoch":world.data["worldEpoch"],"requestId":"local-smoke-move", "subjects":[actor["id"]],"kind":"move","point":target})
    receipt=client.submit(prepared)
    if receipt.status not in (200,202):raise RuntimeError("native_move_submission_failed")
    (control/"start.signal").write_text("public_client_ready\n",encoding="ascii")
    deadline=time.monotonic()+20;last=None;observed=None
    while time.monotonic()<deadline and process.poll() is None:
        observed=client.observe();last=client.request(prepared.request_id)
        if observed.status==200:
            current=next((u for u in observed.data.get("ownedUnits",[]) if u["id"]==actor["id"]),None)
            if current and math.hypot(current["x"]-actor["x"],current["y"]-actor["y"])>10:
                tasks=[t for s in last.data.get("subjects",[]) for t in s.get("tasks",[])]
                if last.data.get("nativeDispatchObserved") and any(t.get("executorObserved") for t in tasks):
                    return {"scope":"real_original_full_frame_offline_observation_and_move_not_E4", "sdkVersion":module.SDK_VERSION,
                            "apiVersion":world.data["apiVersion"],"legacyApiVersion":old_world[1]["apiVersion"],
                            "initialOwnedTypes":sorted(u["type"] for u in view.data["ownedUnits"]),
                            "actorId":actor["id"],"before":{"x":actor["x"],"y":actor["y"]},"after":{"x":current["x"],"y":current["y"]},
                            "gameTimeMsBefore":view.data["gameTimeMs"],"gameTimeMsAfter":observed.data["gameTimeMs"],
                            "dynamicActionCount":len(menu.data["actions"]),"request":last.data,"result":"PASS"}
        time.sleep(.05)
    raise RuntimeError("native_move_not_observed")

def stop(process,control):
    if process.poll() is None:
        (control/"stop.signal").write_text("trusted_launcher_stop\n",encoding="ascii")
        try:process.wait(timeout=12)
        except subprocess.TimeoutExpired:process.terminate();process.wait(timeout=5)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--game-root",type=Path,required=True)
    parser.add_argument("--work-dir",type=Path,default=Path(tempfile.gettempdir())/"rusted-warfare-agent"/("session-"+uuid.uuid4().hex[:12]))
    parser.add_argument("--game-ms",type=int,default=600000);parser.add_argument("--wall-seconds",type=int,default=900)
    parser.add_argument("--pace-ms",type=int,default=16);parser.add_argument("--smoke",action="store_true")
    parser.add_argument("--sdk",type=Path,default=HERE.parent/"client.py" if (HERE.parent/"client.py").is_file() else None);parser.add_argument("--agent",type=Path)
    args=parser.parse_args()
    if not 1000<=args.game_ms<=5400000 or not 1<=args.wall_seconds<=7200 or not 0<=args.pace_ms<=1000:parser.error("invalid_local_budget")
    if args.smoke and (not args.sdk or args.agent):parser.error("--smoke needs --sdk and cannot combine --agent")
    tokens=[os.environ.get("B05_TOKEN") or secrets.token_urlsafe(32),os.environ.get("B05_TOKEN1") or secrets.token_urlsafe(32)]
    if any(len(t)<32 or any(c.isspace() for c in t) for t in tokens) or tokens[0]==tokens[1]:parser.error("two_distinct_valid_credentials_required")
    if not args.smoke and not args.agent and not os.environ.get("B05_TOKEN"):parser.error("set B05_TOKEN for an external client, or use --agent/--smoke")
    game=checked_game(args.game_root);work=args.work_dir.resolve();run=isolate(game,work);control=work/"control";cp=compile_host(run,work)
    flags={"creationflags":subprocess.CREATE_NO_WINDOW} if os.name=="nt" else {}
    env=dict(os.environ,B05_TOKEN=tokens[0],B05_TOKEN1=tokens[1]);process=None;agent=None;result=None
    command=["java",*EXPORTS,"-Djava.awt.headless=true","-Dfile.encoding=UTF-8",f"-Db06.schema={schema_directory()/'agent-api-0.2.0.json'}",
             f"-Dlocal.gameMs={args.game_ms}",f"-Dlocal.wallSeconds={args.wall_seconds}",f"-Dlocal.paceMs={args.pace_ms}",
             f"-javaagent:{work/'observer.jar'}",f"-Db02.agent.audit={control/'observer.jsonl'}","-cp",cp,"LocalAgentHost",str(control)]
    try:
        with (work/"server.log").open("wb") as log:
            process=subprocess.Popen(command,cwd=run,env=env,stdout=log,stderr=subprocess.STDOUT,**flags)
            info=wait_ready(control,process);print(json.dumps({"url":info["url"],"serverPid":process.pid,"apiVersion":"0.2.0"}),flush=True)
            if args.smoke:result=smoke(args.sdk,info,tokens,control,process)
            else:
                if args.agent:
                    ce=dict(os.environ,B05_URL=info["url"],B05_TOKEN=tokens[0],B06_CLIENT_WALL=str(args.wall_seconds+10));ce.pop("B05_TOKEN1",None)
                    with (work/"agent.log").open("wb") as agentlog:
                        agent=subprocess.Popen([sys.executable,str(args.agent.resolve()),"--out",str(control/"agent-output"),"--ready",str(control/"agent.ready")],env=ce,stdout=agentlog,stderr=subprocess.STDOUT,**flags)
                (control/"start.signal").write_text("operator_started\n",encoding="ascii");process.wait(timeout=args.wall_seconds+15)
    finally:
        if process is not None:stop(process,control)
        if agent is not None and agent.poll() is None:agent.terminate();agent.wait(timeout=5)
        if result is not None:
            result["serverExit"]=process.returncode;result["processCleaned"]=process.poll() is not None
            result["gameJarSHA256"]=sha(run/"game-lib.jar");result["sourceJarUnchanged"]=sha(game/"game-lib.jar")==JAR_SHA
            encoded=json.dumps(result,ensure_ascii=False,indent=2)
            if any(t in encoded for t in tokens):raise RuntimeError("credential_in_evidence")
            (work/"smoke-result.json").write_text(encoded+"\n",encoding="utf-8")
            print(json.dumps({"smoke":result["result"],"serverExit":result["serverExit"],"processCleaned":result["processCleaned"]}))
    if process.returncode:raise SystemExit(process.returncode)

if __name__=="__main__":main()

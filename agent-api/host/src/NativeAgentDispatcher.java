import com.corrodinggames.rts.game.n;
import com.corrodinggames.rts.game.units.*;
import android.graphics.PointF;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.lang.management.*;

/** One owner thread; networking sees immutable JSON and primitive metadata only. */
public final class NativeAgentDispatcher {
    record Reply(int status,String json){}
    static final class Entry {
        final int player;final String externalId,internalId,operation,fingerprint;final Map<String,Object> body;
        final long received,queued;final CompletableFuture<Reply> initial=new CompletableFuture<>();
        final AtomicReference<String> safeJson=new AtomicReference<>();
        long handled,submitted;int handledFrame=-1,submittedFrame=-1;String rejection,terminalSafeJson;boolean engineSubmitted;Map<String,Object> safeProduct;
        Entry(int player,String operation,Map<String,Object> body,long received){this.player=player;this.operation=operation;this.body=body;externalId=(String)body.get("requestId");internalId="player"+player+":"+externalId;fingerprint=NativeAgentRequestStore.fingerprint(operation,body);this.received=received;queued=System.nanoTime();}
    }
    static final class Job {
        final String operation,arg;final int player;final Entry entry;final long received,queued=System.nanoTime();final CompletableFuture<Reply> future;
        Job(String operation,String arg,int player,Entry entry,long received){this.operation=operation;this.arg=arg;this.player=player;this.entry=entry;this.received=received;future=entry==null?new CompletableFuture<>():entry.initial;}
    }
    final Thread owner=Thread.currentThread();final NativeFullEngineSession session;final NativeCommandLifecycleObserver observer;
    final boolean nativeNetworkWorld;final n boundNetworkPlayer;
    final Set<Object> boundNetworkConnections=Collections.newSetFromMap(new IdentityHashMap<>());
    final NativeFullEngineObservation monitor;final NativePlayerProjection projection;final NativeObserverHistory history;
    final Map<Integer,n> players=new LinkedHashMap<>();final Map<Integer,NativeCommandChannel> commands=new HashMap<>();final Map<Integer,NativeActionChannel> actions=new HashMap<>();
    final ArrayBlockingQueue<Job> queue;final ConcurrentHashMap<String,Entry> entries=new ConcurrentHashMap<>();final Object admission=new Object();
    final AtomicReferenceArray<String> worlds=new AtomicReferenceArray<>(2);final java.io.BufferedWriter auditFile;
    final NativeAgentRequestStore requestStore;long compactedEntries,storeFailures;
    final String epoch=System.getProperty("b07.worldEpoch",UUID.randomUUID().toString());volatile String state="INITIALIZING";long processed,totalEngineJobNanos,serializingNanos,observingNanos,totalQueueNanos,projectionFailures,retainedPayloadBytes;
    final AtomicLong overloads=new AtomicLong(),replays=new AtomicLong(),conflicts=new AtomicLong();int peakQueue;final int recordCapacity=4096;
    NativeAgentDispatcher(NativeFullEngineSession session,Path historyDir,int capacity)throws Exception {
        this(session,historyDir,capacity,new int[]{0,1});
    }
    NativeAgentDispatcher(NativeFullEngineSession session,Path historyDir,int capacity,int[] controlledPlayers)throws Exception {
        nativeNetworkWorld=session.engine.bX.B;boundNetworkPlayer=nativeNetworkWorld?session.engine.bX.z:null;
        if(nativeNetworkWorld)boundNetworkConnections.addAll(session.engine.bX.aM);
        if(session.engine.bX.B&&(session.engine.bX.z==null||controlledPlayers.length!=1||controlledPlayers[0]!=session.engine.bX.z.k||n.k(controlledPlayers[0])!=session.engine.bX.z))throw new IllegalStateException("network_local_player_binding_required");
        this.session=session;queue=new ArrayBlockingQueue<>(capacity);observer=new NativeCommandLifecycleObserver(session.engine,epoch,true);monitor=new NativeFullEngineObservation(observer);projection=new NativePlayerProjection(session.engine);
        for(int p:controlledPlayers){
            n player=n.k(p);if(player==null)throw new IllegalStateException("missing native player");players.put(p,player);commands.put(p,new NativeCommandChannel(session.engine,player));
            NativeActionChannel channel=new NativeActionChannel(session.engine,player,observer);actions.put(p,channel);
            // 只留一个回调收集器。
            if(players.size()>1)observer.extensions.remove(channel);
        }
        requestStore=Boolean.getBoolean("b06.diskHistory")?new NativeAgentRequestStore(historyDir.resolveSibling("safe-requests"),epoch):null;
        history=new NativeObserverHistory(observer,historyDir);auditFile=Files.newBufferedWriter(historyDir.resolveSibling("engine-jobs.jsonl"),java.nio.charset.StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);state="RUNNING";publishWorld();
    }
    void thread(){if(Thread.currentThread()!=owner)throw new IllegalStateException("engine thread required");}
    boolean authorizedPlayer(int player){return players.containsKey(player);}
    static Map<String,Object> map(Object...kv){return NativeAgentProtocol.map(kv);}
    static Reply error(int code,String message){return new Reply(code,NativeAgentJson.stringify(NativeAgentApi.error(message)));}
    static String key(int player,String id){return player+":"+id;}
    Reply replay(Entry e){replays.incrementAndGet();Map<String,Object> out=NativeAgentProtocol.object(NativeAgentJson.parse(e.safeJson.get()));out.put("idempotentReplay",true);return new Reply(200,NativeAgentJson.stringify(out));}
    Object admit(int player,String operation,Map<String,Object> body,long received){
        if(!authorizedPlayer(player))return error(401,"unauthorized");
        synchronized(admission){
            if(!epoch.equals(body.get("worldEpoch")))return error(409,"world_epoch_mismatch");
            if(!state.equals("RUNNING"))return error(503,"world_unavailable");
            String id=(String)body.get("requestId"),key=key(player,id);Entry old=entries.get(key);
            if(old!=null){if(!old.fingerprint.equals(NativeAgentRequestStore.fingerprint(operation,body))){conflicts.incrementAndGet();return error(409,"request_id_conflict");}return replay(old);}
            if(requestStore!=null)try{NativeAgentRequestStore.Stored saved=requestStore.load(player,id);if(saved!=null){if(!saved.fingerprint().equals(NativeAgentRequestStore.fingerprint(operation,body))){conflicts.incrementAndGet();return error(409,"request_id_conflict");}replays.incrementAndGet();Map<String,Object> summary=NativeAgentProtocol.object(NativeAgentJson.parse(saved.safeJson()));summary.put("idempotentReplay",true);return new Reply(200,NativeAgentJson.stringify(summary));}}catch(java.io.IOException failure){return error(503,"request_store_unavailable");}
            long bytes=NativeAgentJson.canonical(body).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if(entries.size()>=recordCapacity||retainedPayloadBytes+bytes>8*1024*1024){overloads.incrementAndGet();return error(503,"request_registry_capacity");}
            Entry entry=new Entry(player,operation,body,received);entry.safeJson.set(NativeAgentJson.stringify(map("worldEpoch",epoch,"playerId",Integer.toString(player),"requestId",id,"stage","QUEUED_FOR_ENGINE","engineSubmitted",false,"nativeDispatchObserved",false,"result","unknown","transport",map("receivedNanos",Long.toString(received),"queuedNanos",Long.toString(entry.queued)),"clock","process_monotonic_nanoseconds")));
            entries.put(key,entry);if(!queue.offer(new Job(operation,null,player,entry,received))){entries.remove(key,entry);overloads.incrementAndGet();return error(503,"engine_queue_full");}
            retainedPayloadBytes+=bytes;peakQueue=Math.max(peakQueue,queue.size());return entry.initial;
        }
    }
    Object read(int player,String operation,String arg,long received){
        if(!authorizedPlayer(player))return error(401,"unauthorized");
        if(operation.equals("world"))return new Reply(200,worlds.get(player));
        if(!state.equals("RUNNING")){
            if(operation.equals("request")){Entry e=entries.get(key(player,arg));return e==null?storedReply(player,arg):new Reply(200,e.safeJson.get());}
            return error(503,"world_unavailable");
        }
        synchronized(admission){
            if(!state.equals("RUNNING"))return error(503,"world_unavailable");Job job=new Job(operation,arg,player,null,received);
            if(!queue.offer(job)){overloads.incrementAndGet();return error(503,"engine_queue_full");}peakQueue=Math.max(peakQueue,queue.size());return job.future;
        }
    }
    Reply storedReply(int player,String id){if(requestStore!=null)try{NativeAgentRequestStore.Stored r=requestStore.load(player,id);if(r!=null){Map<String,Object> summary=NativeAgentProtocol.object(NativeAgentJson.parse(r.safeJson()));summary.put("historySummary",true);summary.put("worldState",state);return new Reply(200,NativeAgentJson.stringify(summary));}}catch(java.io.IOException failure){return error(503,"request_store_unavailable");}return error(404,"request_unavailable");}
    void compact()throws Exception {
        thread();if(requestStore==null)return;
        synchronized(admission){for(Entry e:new ArrayList<>(entries.values())){
            NativeCommandLifecycleObserver.Record r=observer.requests.get(e.internalId);
            boolean archived=r!=null&&NativeObserverHistory.ARCHIVED.equals(r.stage);
            if(!archived&&!(r==null&&e.rejection!=null&&!e.engineSubmitted))continue;
            try{requestStore.save(e.player,e.externalId,e.fingerprint,safeRefresh(e),archived?NativeAgentRequestStore.TerminalBasis.OBSERVER_ARCHIVED:NativeAgentRequestStore.TerminalBasis.REJECTED_BEFORE_NATIVE_SUBMISSION);}
            catch(java.io.IOException failure){storeFailures++;continue;}
            entries.remove(key(e.player,e.externalId),e);retainedPayloadBytes-=NativeAgentJson.canonical(e.body).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if(archived){observer.requests.remove(e.internalId);commands.get(e.player).releaseArchivedIdentity(e.internalId);}
            monitor.latencies.removeIf(v->e.internalId.equals(((Map<?,?>)v).get("requestId")));compactedEntries++;
        }}
    }
    String serialize(Object dto){thread();long began=System.nanoTime();String out=NativeAgentJson.stringify(dto);serializingNanos+=System.nanoTime()-began;return out;}
    String minimalReceipt(Entry e,String limitation){
        thread();NativeCommandLifecycleObserver.Record r=observer.requests.get(e.internalId);boolean dispatched=r!=null&&r.dispatched;
        return NativeAgentJson.stringify(map("worldEpoch",epoch,"playerId",Integer.toString(e.player),"requestId",e.externalId,"stage",dispatched?"NATIVE_DISPATCH_OBSERVED":e.engineSubmitted?"ENGINE_SUBMITTED":e.rejection!=null?"REJECTED":"UNKNOWN",
            "engineSubmitted",e.engineSubmitted,"nativeDispatchObserved",dispatched,"result",e.rejection==null?"unknown":"rejected","limitation",limitation,"asOfFrame",session.engine.bx,"worldState",state));
    }
    String safeRefresh(Entry e){thread();try{
        if(!state.equals("RUNNING")&&e.terminalSafeJson!=null){Map<String,Object> historical=NativeAgentProtocol.object(NativeAgentJson.parse(e.terminalSafeJson));historical.put("worldState",state);historical.put("historySummary",true);historical.put("historicalEvidence",true);String safe=serialize(historical);e.safeJson.set(safe);return safe;}
        String safe=refresh(e);Map<String,Object> dto=NativeAgentProtocol.object(NativeAgentJson.parse(safe));
        if(Set.of("effect_confirmed","interrupted","cancelled","rejected").contains(String.valueOf(dto.get("result"))))e.terminalSafeJson=safe;
        return safe;
    }catch(Exception failure){projectionFailures++;String safe=minimalReceipt(e,"projection_unavailable");e.safeJson.set(safe);return safe;}}
    void publishWorld(){thread();for(int player:players.keySet())worlds.set(player,serialize(map("apiVersion",NativeAgentApi.VERSION,"features",NativeAgentApi.features(),"worldEpoch",epoch,"playerId",Integer.toString(player),"frame",session.engine.bx,"gameTimeMs",session.engine.by,"state",state,"map",session.engine.dl,"mode",nativeNetworkWorld?"native_tcp_multiplayer_recording":"offline_native_replay_recording","localPlayerId",session.engine.bs==null?null:Integer.toString(session.engine.bs.k),"nativeTerminal",session.engine.dq||session.engine.dt,nativeNetworkWorld?"nativeLocalPlayerResult":"nativePlayer0Result",session.engine.dq?"VICTORY":session.engine.dt?"DEFEAT":"ONGOING","serverPid",Long.toString(ProcessHandle.current().pid()))));}
    void audit(Map<String,Object> row)throws java.io.IOException {auditFile.write(NativeAgentJson.stringify(row));auditFile.newLine();}
    void beforeFrame()throws Exception {
        thread();
        if(nativeNetworkWorld&&(!session.engine.bX.B||session.engine.bs!=boundNetworkPlayer||session.engine.bX.z!=boundNetworkPlayer||session.engine.bX.ar!=0||session.engine.bX.C()==0||!session.engine.bX.aM.containsAll(boundNetworkConnections))){fail();throw new IllegalStateException("native_network_world_binding_changed");}
        thread();long began=System.nanoTime();for(int k=0;k<32&&System.nanoTime()-began<2_000_000;k++){
            Job job=queue.poll();if(job==null)break;long start=System.nanoTime();Reply response;
            try{response=handle(job);}catch(NativeAgentProtocol.Fault f){response=error(f.status,f.code);}catch(Exception ex){response=error(500,"internal_error");audit(map("kind","internal_error","type",ex.getClass().getName(),"frame",session.engine.bx));}
            long done=System.nanoTime();processed++;totalEngineJobNanos+=done-start;totalQueueNanos+=start-job.queued;
            audit(map("kind","engine_job","operation",job.operation,"player",job.player,"externalRequestId",job.entry==null?null:job.entry.externalId,"thread",Thread.currentThread().getName(),"frame",session.engine.bx,"outerCalls",session.outerCalls,"receivedNanos",Long.toString(job.received),"queuedNanos",Long.toString(job.queued),"startedNanos",Long.toString(start),"durationNanos",done-start,"status",response.status));
            job.future.complete(response);
        }
    }
    Reply handle(Job job)throws Exception {
        thread();n player=players.get(job.player);if(job.entry!=null){
            try{submit(job.entry,player);}catch(IllegalArgumentException ex){String why=String.valueOf(ex.getMessage());job.entry.rejection=why.contains("unverified")||why.contains("interceptor")?"unsupported_player_route":job.entry.operation.equals("action")?"native_action_unavailable":"native_command_precondition";}
            String json=safeRefresh(job.entry);return job.entry.rejection==null?new Reply(200,json):error(job.entry.rejection.equals("unit_unavailable")?404:(job.entry.rejection.equals("native_action_unavailable")||(job.entry.rejection.equals("native_command_precondition")&&Set.of("attack","attack_move").contains(job.entry.body.get("kind"))))?422:400,job.entry.rejection);
        }
        if(job.operation.equals("map"))return new Reply(200,serialize(projection.staticMap(epoch)));
        if(job.operation.equals("observe")){long began=System.nanoTime();Map<String,Object> dto=projection.observe(player,epoch);observingNanos+=System.nanoTime()-began;return new Reply(200,serialize(dto));}
        if(job.operation.equals("actions")){am u=projection.owned(Long.parseLong(job.arg),player);if(!(u instanceof y))throw new NativeAgentProtocol.Fault(404,"unit_unavailable");return new Reply(200,serialize(projection.actions((y)u,player,actions.get(job.player),epoch)));}
        if(job.operation.equals("request")){Entry e=entries.get(key(job.player,job.arg));return e==null?storedReply(job.player,job.arg):new Reply(200,safeRefresh(e));}
        throw new NativeAgentProtocol.Fault(404,"not_found");
    }
    void submit(Entry e,n player)throws Exception {
        thread();e.handled=System.nanoTime();e.handledFrame=session.engine.bx;
        if(!state.equals("RUNNING")){e.rejection="world_unavailable";return;}
        Map<String,Object> body=e.body;List<Long> ids=new ArrayList<>();
        if(e.operation.equals("action"))ids.add(Long.parseLong((String)body.get("actorId")));else for(String id:(List<String>)body.get("subjects"))ids.add(Long.parseLong(id));
        // 缺失和越权共用错误。
        for(long id:ids)if(!(projection.owned(id,player)instanceof y)){e.rejection="unit_unavailable";return;}
        Long target=body.get("targetId")==null?null:Long.valueOf((String)body.get("targetId"));
        if(target!=null&&projection.visibleObject(target,player)==null){e.rejection="unit_unavailable";return;}
        if("attack".equals(body.get("kind"))){
            am enemy=projection.visibleObject(target,player);boolean hasWeapon=false,canTarget=false;
            for(long id:ids){com.corrodinggames.rts.game.units.y actor=(com.corrodinggames.rts.game.units.y)projection.owned(id,player);
                hasWeapon|=actor.l();canTarget|=actor!=enemy&&aq.a(actor,enemy);}
            // 与正常右键攻击的B/q/敌对关系相同；不以自动索敌姿态替代显式攻击资格。
            if(!player.c(enemy.bX)||!hasWeapon||!canTarget){e.rejection="native_command_precondition";return;}
        }
        if("attack_move".equals(body.get("kind"))){
            boolean hasWeapon=false,canMove=false;
            for(long id:ids){com.corrodinggames.rts.game.units.y actor=(com.corrodinggames.rts.game.units.y)projection.owned(id,player);hasWeapon|=actor.l();canMove|=actor.aS();}
            if(!hasWeapon||!canMove){e.rejection="native_command_precondition";return;}
        }
        Map<String,Object> p=(Map<String,Object>)body.get("point");float x=p==null?0:((Number)p.get("x")).floatValue(),y=p==null?0:((Number)p.get("y")).floatValue();
        long attempt=System.nanoTime();
        if(e.operation.equals("action")){
            NativeActionChannel channel=actions.get(e.player);NativeActionChannel.Resolved resolved;
            try{resolved=channel.resolve((com.corrodinggames.rts.game.units.y)projection.owned(ids.get(0),player),(String)body.get("actionId"));}
            catch(IllegalArgumentException ex){e.rejection="action_unavailable";return;}
            if(resolved.actor.bX!=player){e.rejection="action_unavailable";return;}
            channel.submit(new NativeActionChannel.Request(e.internalId,epoch,ids.get(0),(String)body.get("actionId"),p==null?null:new PointF(x,y),null,(Boolean)body.get("cancel")));
            NativeCommandLifecycleObserver.Record ar=observer.requests.get(e.internalId);if(ar!=null&&ar.stage.equals("adapter_rejected")){String why=String.valueOf(ar.action.get("rejection"));e.rejection=why.contains("unverified")||why.contains("interceptor")?"unsupported_player_route":"native_action_unavailable";}
        }else{
            NativeCommandChannel.Kind kind=NativeCommandChannel.Kind.valueOf(((String)body.get("kind")).toUpperCase(Locale.ROOT));
            if(kind==NativeCommandChannel.Kind.BUILD){
                // 原生当前菜单限定建造入口。
                as buildType=ar.a((String)body.get("buildType"));if(buildType==null){e.rejection="action_unavailable";return;}
                for(long id:ids){boolean found=false;for(NativeActionChannel.Resolved r:actions.get(e.player).actions((com.corrodinggames.rts.game.units.y)projection.owned(id,player)))
                    if(r.actor.bX==player&&NativeActionChannel.call(r.action,"e").toString().equals("placeBuilding")&&Objects.equals(NativeActionChannel.call(r.action,"i"),buildType)
                        &&r.action.getClass().getMethod("c",am.class,boolean.class).getDeclaringClass()==NativeActionChannel.S.getMethod("c",am.class,boolean.class).getDeclaringClass()
                        &&((Number)NativeActionChannel.call(r.action,"t")).intValue()==((Number)body.get("tech")).intValue()
                        &&NativeActionChannel.predicate(r.action,"b",r.actor)&&!NativeActionChannel.predicate(r.action,"g",r.actor)&&NativeActionChannel.policy(r.action,"a",r.actor,true)){found=true;break;}
                    if(!found){e.rejection="action_unavailable";return;}}
            }
            observer.submit(commands.get(e.player),new NativeCommandChannel.Request(e.internalId,ids,kind,NativeCommandChannel.QueuePolicy.valueOf(((String)body.get("queuePolicy")).toUpperCase(Locale.ROOT)),x,y,target,
                kind==NativeCommandChannel.Kind.BUILD?(String)body.get("buildType"):(String)body.get("stance"),((Number)body.get("tech")).intValue()));
        }
        NativeCommandLifecycleObserver.Record record=observer.requests.get(e.internalId);e.engineSubmitted=record!=null&&record.packetId!=null;
        if(e.engineSubmitted){if(nativeNetworkWorld)record.networkEvidence=map("level",session.engine.bX.C?"confirmed":"partial","mechanism",session.engine.bX.C?"same_jvm_native_packet_identity":"network_roundtrip_not_yet_observed");e.submitted=System.nanoTime();e.submittedFrame=session.engine.bx;e.safeJson.set(minimalReceipt(e,"effect_not_yet_confirmed"));monitor.submitted(e.internalId,attempt,session.outerCalls);}
    }
    String external(int player,Object internal){if(!(internal instanceof String))return null;String prefix="player"+player+":";String id=(String)internal;return id.startsWith(prefix)?id.substring(prefix.length()):null;}
    String refresh(Entry e)throws Exception {
        thread();Map<String,Object> out=map("worldEpoch",epoch,"playerId",Integer.toString(e.player),"requestId",e.externalId,"stage",e.rejection==null?"RECEIVED":"REJECTED","engineSubmitted",e.engineSubmitted,"nativeDispatchObserved",false,"result",e.rejection==null?"unknown":"rejected",
            "clock","process_monotonic_nanoseconds","transport",map("receivedNanos",Long.toString(e.received),"queuedNanos",Long.toString(e.queued),"engineHandledNanos",e.handled==0?null:Long.toString(e.handled),"engineHandledFrame",e.handledFrame<0?null:e.handledFrame,
                "nativeSubmitNanos",e.submitted==0?null:Long.toString(e.submitted),"nativeSubmitFrame",e.submittedFrame<0?null:e.submittedFrame),"asOfFrame",session.engine.bx,"worldState",state);
        if(e.rejection!=null)out.put("rejection",e.rejection);
        if(observer.requests.containsKey(e.internalId)){
            NativeCommandLifecycleObserver.Record registered=observer.requests.get(e.internalId);
            Map<String,Object> raw=NativeObserverHistory.ARCHIVED.equals(registered.stage)?NativeAgentProtocol.object(NativeAgentJson.parse(history.queryJson(e.internalId))):observer.queryInternal(e.internalId);
            boolean dispatched="native_dispatch_returned".equals(raw.get("stage"));out.put("nativeDispatchObserved",dispatched);out.put("stage",dispatched?"NATIVE_DISPATCH_OBSERVED":e.engineSubmitted?"ENGINE_SUBMITTED":"REJECTED");
            if(session.engine.bX.B&&!session.engine.bX.C&&e.engineSubmitted&&!dispatched)out.put("limitation","network_roundtrip_request_identity_unresolved");
            if(registered.networkEvidence!=null)out.put("networkAttribution",new LinkedHashMap<>(registered.networkEvidence));
            List<Object> subjects=new ArrayList<>();boolean ambiguous=false,interrupted=false,confirmed=false;
            for(Map<String,Object> s:(List<Map<String,Object>>)raw.getOrDefault("subjects",List.of())){
                String id=(String)s.get("subjectId");Map<String,Object> row=map("id",e.operation.equals("action")?e.body.get("actorId"):id,"admission","unknown","result","unknown");
                if(projection.owned(Long.parseLong(id),players.get(e.player))!=null){
                    String admission=(String)s.get("admission");row.put("admission",Boolean.TRUE.equals(s.get("filtered"))?"native_filtered":admission.equals("waypoint_added")?"task_observed":admission.startsWith("native_stop")?"stop_observed":admission.startsWith("rejected_")?"native_rejected":"unknown");
                    List<Object> ts=new ArrayList<>();for(Map<String,Object> t:(List<Map<String,Object>>)s.get("tasks")){
                        String effect=(String)t.get("effectCompletion"),termination=(String)t.get("termination"),result="unknown";
                        if("ambiguous".equals(effect)){result="ambiguous";ambiguous=true;}
                        if(Set.of("replaced_by_request","stopped_by_request").contains(termination)){result="interrupted";interrupted=true;}
                        boolean legalTarget=e.body.get("targetId")==null||projection.visibleObject(Long.parseLong((String)e.body.get("targetId")),players.get(e.player))!=null;
                        if("confirmed_in_observed_path".equals(effect)&&legalTarget){result="effect_confirmed";confirmed=true;}
                        ts.add(map("result",result,"nativeTaskKind",((Map<String,Object>)t.get("payload")).get("kind"),"executorObserved",((Number)t.get("executorEvent")).longValue()>0,"positionProgressObserved",t.get("positionProgressObserved"),"interruptedBy",external(e.player,t.get("interruptedBy")),"reason",result.equals("unknown")?"insufficient_evidence":result.equals("ambiguous")?"attribution_unresolved":result.equals("interrupted")?"registered_successor":"native_goal_branch"));
                    }row.put("tasks",ts);if(!ts.isEmpty())out.put("stage","TASK_OBSERVED");
                }subjects.add(row);
            }out.put("subjects",subjects);
            Map<String,Object> action=(Map<String,Object>)raw.get("action");if(action!=null){
                out.put("handlerObserved",Boolean.TRUE.equals(action.get("handlerObserved")));out.put("queueOperationObserved",Boolean.TRUE.equals(action.get("queueOperationObserved")));
                if("adapter_rejected".equals(raw.get("stage"))){out.put("stage","REJECTED");out.put("result","rejected");out.put("rejection",e.rejection==null?"native_action_unavailable":e.rejection);}
                if("confirmed_native_remove_and_refund_path".equals(action.get("cancellation"))){out.put("result","cancelled");out.put("cancellation","native_remove_and_refund_observed");}
                if("cancelled_by_request".equals(action.get("termination"))){interrupted=true;out.put("interruptedBy",external(e.player,action.get("interruptedBy")));}
                if("confirmed_native_product_creation".equals(action.get("effectCompletion"))){
                    if(e.safeProduct==null)for(String line:history.evidenceJsonFor(e.internalId)){
                        Map<String,Object> event=NativeAgentProtocol.object(NativeAgentJson.parse(line));if(!event.get("fact").equals("native_product_returned"))continue;
                        Map<String,Object> data=(Map<String,Object>)event.get("data"),product=(Map<String,Object>)data.get("product");if(product==null)continue;
                        am u=projection.owned(Long.parseLong((String)product.get("id")),players.get(e.player));if(u!=null)e.safeProduct=map("id",Long.toString(u.eh),"type",product.get("type"),"createdFrame",event.get("engineFrame"),"evidenceRef","own_product_creation");
                    }
                    if(e.safeProduct!=null){out.put("product",e.safeProduct);out.put("stage","EFFECT_CONFIRMED");confirmed=true;}
                }
            }
            List<String> taskResults=new ArrayList<>();for(Object subject:subjects){Map<String,Object> row=(Map<String,Object>)subject;List<Map<String,Object>> ts=(List<Map<String,Object>>)row.getOrDefault("tasks",List.of());
                if(!ts.isEmpty()){List<String> rs=new ArrayList<>();for(Map<String,Object> t:ts)rs.add((String)t.get("result"));row.put("result",rs.stream().allMatch("effect_confirmed"::equals)?"effect_confirmed":rs.stream().allMatch("interrupted"::equals)?"interrupted":rs.contains("ambiguous")?"ambiguous":"unknown");taskResults.addAll(rs);}else taskResults.add("unknown");}
            if(ambiguous)out.put("result","ambiguous");else if(interrupted&&!taskResults.isEmpty()&&taskResults.stream().allMatch("interrupted"::equals))out.put("result","interrupted");else if(e.safeProduct!=null||(confirmed&&!taskResults.isEmpty()&&taskResults.stream().allMatch("effect_confirmed"::equals)))out.put("result","effect_confirmed");
            for(Object value:monitor.latencies){Map<String,Object> m=(Map<String,Object>)value;if(e.internalId.equals(m.get("requestId"))){out.put("nativeDispatch",map("frame",m.get("dispatchFrame"),"logicFrameDelay",m.get("logicFrameDelay"),"outerCallDelay",m.get("outerCallDelay"),"submitToDispatchNanos",Long.toString(((Number)m.get("wallNanos")).longValue())));break;}}
            if(observer.fault!=null){out.put("result","unknown");out.put("stage","UNKNOWN");out.remove("product");out.put("limitation","observation_unavailable");}
        }
        String safe=serialize(out);e.safeJson.set(safe);return safe;
    }
    void afterFrame()throws Exception {
        thread();if(!observer.frames.isEmpty()||observer.extensions.stream().anyMatch(x->!x.balanced()))observer.coverageFault("unbalanced full engine boundary");
        publishWorld();if(session.engine.bx%600==0){for(Entry e:entries.values())if(observer.requests.containsKey(e.internalId)&&!NativeObserverHistory.ARCHIVED.equals(observer.requests.get(e.internalId).stage))safeRefresh(e);history.checkpoint(128);compact();}
    }
    void close()throws Exception {
        thread();synchronized(admission){state="CLOSING";}
        Job job;while((job=queue.poll())!=null){if(job.entry!=null){job.entry.rejection="world_closed_before_submission";job.future.complete(new Reply(503,safeRefresh(job.entry)));}else job.future.complete(error(503,"world_unavailable"));}
        for(Entry e:entries.values())safeRefresh(e);history.checkpoint(4096);compact();history.close();state="CLOSED";for(Entry e:entries.values())safeRefresh(e);publishWorld();auditFile.flush();auditFile.close();if(requestStore!=null)requestStore.close();
    }
    void fail(){thread();synchronized(admission){state="ERROR";}Job job;while((job=queue.poll())!=null){if(job.entry!=null&&!job.entry.engineSubmitted)job.entry.rejection="world_error_before_submission";job.future.complete(error(503,"world_unavailable"));}
        for(Entry e:entries.values())safeRefresh(e);publishWorld();}
    Map<String,Object> stats()throws Exception {thread();return map("compactedEntries",compactedEntries,"storeFailures",storeFailures,"requestStore",requestStore==null?null:requestStore.stats(),"state",state,"queueCapacity",queue.remainingCapacity()+queue.size(),"queueSize",queue.size(),"peakQueue",peakQueue,"requestRegistrySize",entries.size(),"requestRegistryCapacity",recordCapacity,"retainedPayloadBytes",retainedPayloadBytes,"payloadByteBudget",8*1024*1024,"overloads",overloads.get(),"idempotentReplays",replays.get(),"conflicts",conflicts.get(),"processedJobs",processed,"engineJobNanos",totalEngineJobNanos,"queueWaitNanos",totalQueueNanos,"serializationNanos",serializingNanos,"observationNanos",observingNanos,"projectionFailures",projectionFailures,"history",history.stats(),"terminalCoreObservations",new ArrayList<>(monitor.terminalCoreObservations),"scope","single JVM world; no restart recovery; safe cached closed-world results; bounded ingress and registry");}
}

import com.corrodinggames.rts.game.n;
import com.corrodinggames.rts.game.units.am;
import java.nio.file.*;
import java.util.*;

/** Small offline host: native outer frame, public player projection, no fixtures. */
public final class LocalAgentHost {
    public static void main(String[] args) {
        int status=1;
        try { status=run(Paths.get(args[0]).toAbsolutePath()); }
        catch(Throwable failure) { System.err.println("local_host_failed: "+failure.getClass().getSimpleName()); }
        System.exit(status);
    }
    static int run(Path control)throws Exception {
        if(!Files.isDirectory(control)||Files.exists(control.resolve("ready.json")))throw new IllegalArgumentException("new_control_directory_required");
        Thread.currentThread().setName("local-native-engine");
        NativeFullEngineSession session=new NativeFullEngineSession("maps/skirmish/[p2]Small_Island (2p).tmx",e->{
            e.bX.ay.c=0;e.bX.ay.d=2;e.bX.ay.e=true;e.bX.ay.g=1;e.bX.ay.h=1;e.bX.ay.l=false;
        });
        if(n.k(0).o!=4000||n.k(1).o!=4000||am.bE.size()!=4)throw new IllegalStateException("unexpected_natural_initial_world");
        System.setProperty("b06.diskHistory","true");
        NativeAgentDispatcher dispatcher=new NativeAgentDispatcher(session,control.resolve("history"),128);
        NativeAgentHttpService http=null;String reason="ERROR";long began=System.nanoTime();
        int initialFrame=session.engine.bx,initialGameMs=session.engine.by;
        try {
            session.startRecording("B04-local-host.replay");
            http=new NativeAgentHttpService(dispatcher,0,System.getenv("B05_TOKEN"),System.getenv("B05_TOKEN1"));
            Files.writeString(control.resolve("ready.json"),NativeAgentJson.stringify(NativeAgentProtocol.map(
                "url","http://127.0.0.1:"+http.port(),"worldEpoch",dispatcher.epoch,"apiVersion","0.2.0",
                "serverPid",Long.toString(ProcessHandle.current().pid()),"scope","trusted_local_offline")),StandardOpenOption.CREATE_NEW);
            while(!Files.exists(control.resolve("start.signal"))&&!Files.exists(control.resolve("stop.signal"))&&System.nanoTime()-began<30_000_000_000L){dispatcher.beforeFrame();Thread.sleep(2);}
            int gameLimit=Integer.getInteger("local.gameMs",600000),pace=Integer.getInteger("local.paceMs",16);
            long wallLimit=Long.getLong("local.wallSeconds",900L)*1_000_000_000L;
            reason=Files.exists(control.resolve("start.signal"))?"GAME_BUDGET":"START_TIMEOUT";
            while(reason.equals("GAME_BUDGET")&&session.engine.by-initialGameMs<gameLimit&&System.nanoTime()-began<wallLimit&&!Files.exists(control.resolve("stop.signal"))){
                dispatcher.beforeFrame();session.step();dispatcher.afterFrame();
                if(dispatcher.observer.fault!=null||NativeCommandLifecycleHooks.failures>0)throw new IllegalStateException("native_observer_unavailable");
                if(session.engine.dq||session.engine.dt){reason="NATIVE_TERMINAL";break;}
                if(Files.getFileStore(control).getUsableSpace()<128L*1024*1024||Files.size(dispatcher.history.eventsPath)>256L*1024*1024){reason="LOCAL_RESOURCE_LIMIT";break;}
                if(pace>0)Thread.sleep(pace);
            }
            if(Files.exists(control.resolve("stop.signal")))reason="OPERATOR_STOP";
            else if(System.nanoTime()-began>=wallLimit)reason="WALL_BUDGET";
        } finally {
            try { dispatcher.close(); } finally { try { session.engine.cb.e(); } finally { if(http!=null)http.close(); } }
            Files.writeString(control.resolve("closed.json"),NativeAgentJson.stringify(NativeAgentProtocol.map(
                "reason",reason,"frame",session.engine.bx,"initialFrame",initialFrame,
                "gameTimeMs",session.engine.by,"initialGameTimeMs",initialGameMs,
                "observerFault",dispatcher.observer.fault,"hookFailures",NativeCommandLifecycleHooks.failures,
                "scope","offline_local_host_no_score_or_E4_claim")),StandardOpenOption.CREATE_NEW);
        }
        return Set.of("ERROR","START_TIMEOUT","LOCAL_RESOURCE_LIMIT").contains(reason)?1:0;
    }
}

import java.util.*;

/** Read-only call-site counters, separate from request/effect evidence. */
public final class NativeEngineTrace {
    static final Map<String,Long> counts=new LinkedHashMap<>();
    static double deltaSum;static long coreCalls;static float lastDelta;static String fault;
    public static void entry(String kind,float delta){try{hit(kind);if(kind.equals("engine_core")){coreCalls++;deltaSum+=delta;lastDelta=delta;}}catch(Throwable ex){fault=ex.toString();}}
    public static void hit(String kind){try{counts.merge(kind,1L,Long::sum);}catch(Throwable ex){fault=ex.toString();}}
    public static void object(Object object,float delta){try{hit("world_object_update");if(object instanceof com.corrodinggames.rts.game.f)hit("projectile_update");if(object instanceof com.corrodinggames.rts.game.units.am)hit("unit_update");}catch(Throwable ex){fault=ex.toString();}}
    public static Map<String,Object> state(){return NativeCommandChannel.map("counts",new LinkedHashMap<>(counts),"coreCalls",coreCalls,"inputDeltaSum",deltaSum,"lastInputDelta",lastDelta,"traceFault",fault);}
}

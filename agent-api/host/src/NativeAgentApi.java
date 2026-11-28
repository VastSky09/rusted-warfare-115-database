import java.util.*;
import java.nio.file.*;
/** Versioned transport metadata; no native world access. */
public final class NativeAgentApi {
    static final String VERSION="0.2.0";
    static List<String> features(){return List.of("player_projection","dynamic_actions","batch_commands","request_idempotence_world_local","static_metal_map","safe_result_projection","ordinary_attack","ordinary_attack_move");}
    static Map<String,Object> error(String code){
        boolean capacity=code.contains("capacity")||code.contains("queue_full")||code.equals("transport_busy");
        boolean temporary=code.contains("precondition")||code.equals("action_unavailable")||code.equals("native_action_unavailable");
        boolean unsupported=code.contains("unverified")||code.contains("unsupported");
        String category=capacity?"temporary_capacity":temporary?"native_condition":unsupported?"unsupported_route":code.contains("world_")?"world_lifecycle":code.contains("unauthorized")||code.contains("unavailable")?"access_or_unavailable":"invalid_request";
        return NativeAgentProtocol.map("error",code,"category",category,"retryable",capacity||temporary,"actorCapabilityLost",false,"apiVersion",VERSION);
    }
    static String schema()throws Exception{return Files.readString(Paths.get(System.getProperty("b06.schema","schemas/agent-api-0.2.0.json")));}
    static String schema(String version)throws Exception{
        Path selected=Paths.get(System.getProperty("b06.schema","schemas/agent-api-0.2.0.json"));
        return Files.readString(selected.resolveSibling("agent-api-"+version+".json"));
    }
}

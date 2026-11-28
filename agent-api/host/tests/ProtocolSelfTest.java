import java.util.*;
public final class ProtocolSelfTest {
    static int checks;
    static void require(boolean value){checks++;if(!value)throw new AssertionError("protocol_contract");}
    static Map<String,Object> body(String rest){return (Map<String,Object>)NativeAgentJson.parse("{\"worldEpoch\":\"test-world\",\"requestId\":\"test-1\","+rest+"}");}
    static void rejected(String operation,Map<String,Object> input,String code){try{NativeAgentProtocol.normalize(operation,input);throw new AssertionError("expected_rejection");}catch(NativeAgentProtocol.Fault fault){require(fault.code.equals(code));}}
    public static void main(String[] args)throws Exception{
        Map<String,Object> move=NativeAgentProtocol.normalize("command",body("\"subjects\":[\"4\"],\"kind\":\"move\",\"point\":{\"x\":10,\"y\":20}"));
        require(move.get("queuePolicy").equals("replace"));
        Map<String,Object> attack=NativeAgentProtocol.normalize("command",body("\"subjects\":[\"4\"],\"kind\":\"attack\",\"targetId\":\"8\""));require(attack.get("targetId").equals("8"));
        rejected("command",body("\"subjects\":[\"4\"],\"kind\":\"move\""),"invalid_parameters");
        rejected("command",body("\"subjects\":[\"4\"],\"kind\":\"stop\",\"queuePolicy\":\"append\""),"invalid_parameters");
        rejected("command",body("\"subjects\":[\"4\"],\"kind\":\"stop\",\"admin\":true"),"invalid_parameters");
        rejected("action",body("\"actorId\":\"4\",\"actionId\":\"native-id\",\"targetId\":\"8\""),"target_object_player_entry_unverified");
        require(NativeAgentApi.features().contains("ordinary_attack_move"));
        require(NativeAgentJson.canonical(NativeAgentJson.parse("{\"b\":1,\"a\":2}")).equals("{\"a\":2,\"b\":1}"));
        System.out.println("PASS protocol checks="+checks);
    }
}

import java.util.*;
import java.math.BigDecimal;

/** Transport-only validation. No reference to an original game class. */
public final class NativeAgentProtocol {
    public static final class Fault extends RuntimeException {
        final int status;final String code;Fault(int status,String code){super(code);this.status=status;this.code=code;}
    }
    static Fault bad(){return new Fault(400,"invalid_parameters");}
    static Map<String,Object> map(Object...kv){Map<String,Object> out=new LinkedHashMap<>();for(int i=0;i<kv.length;i+=2)out.put((String)kv[i],kv[i+1]);return out;}
    static Map<String,Object> object(Object v){if(!(v instanceof Map))throw bad();return (Map<String,Object>)v;}
    static void keys(Map<String,Object> v,String...names){if(!Set.of(names).containsAll(v.keySet()))throw bad();}
    static String text(Object v){if(!(v instanceof String)||((String)v).isBlank()||((String)v).length()>160)throw bad();return (String)v;}
    static String requestId(Object v){String s=text(v);if(!s.matches("[A-Za-z0-9._-]{1,96}"))throw bad();return s;}
    static String id(Object v){String s=text(v);if(!s.matches("[1-9][0-9]{0,18}"))throw bad();try{Long.parseLong(s);}catch(Exception e){throw bad();}return s;}
    static BigDecimal number(Object v){if(!(v instanceof BigDecimal)||!Float.isFinite(((BigDecimal)v).floatValue()))throw bad();return (BigDecimal)v;}
    static Object point(Object raw){if(raw==null)return null;Map<String,Object> p=object(raw);keys(p,"x","y");return Collections.unmodifiableMap(map("x",number(p.get("x")),"y",number(p.get("y"))));}
    static Map<String,Object> normalize(String operation,Object raw){
        Map<String,Object> in=object(raw);String rid=requestId(in.get("requestId")),epoch=text(in.get("worldEpoch"));
        if(operation.equals("action")){
            keys(in,"requestId","worldEpoch","actorId","actionId","point","targetId","cancel");
            if(in.get("targetId")!=null)throw new Fault(400,"target_object_player_entry_unverified");
            Object cancel=in.getOrDefault("cancel",false);if(!(cancel instanceof Boolean))throw bad();
            return Collections.unmodifiableMap(map("requestId",rid,"worldEpoch",epoch,"actorId",id(in.get("actorId")),"actionId",text(in.get("actionId")),"point",point(in.get("point")),"targetId",null,"cancel",cancel));
        }
        keys(in,"requestId","worldEpoch","subjects","kind","queuePolicy","point","targetId","buildType","tech","stance");
        if(!(in.get("subjects")instanceof List)||((List<?>)in.get("subjects")).isEmpty())throw bad();
        List<String> ids=new ArrayList<>();for(Object v:(List<?>)in.get("subjects"))ids.add(id(v));
        String kind=text(in.get("kind")),policy=text(in.getOrDefault("queuePolicy","replace"));
        if(!Set.of("move","stop","build","repair","set_attack_mode","attack","attack_move").contains(kind)||!Set.of("replace","append").contains(policy))throw bad();
        Object p=point(in.get("point"));String target=in.get("targetId")==null?null:id(in.get("targetId"));
        String type=in.get("buildType")==null?null:text(in.get("buildType")),stance=in.get("stance")==null?null:text(in.get("stance"));
        int tech=1;if(in.containsKey("tech")){try{tech=number(in.get("tech")).intValueExact();}catch(Exception e){throw bad();}if(tech<1||tech>127)throw bad();}
        if((kind.equals("move")||kind.equals("build")||kind.equals("attack_move"))!=(p!=null)||(kind.equals("repair")||kind.equals("attack"))!=(target!=null)||kind.equals("build")!=(type!=null)||kind.equals("set_attack_mode")!=(stance!=null))throw bad();
        if((kind.equals("stop")||kind.equals("set_attack_mode"))&&!policy.equals("replace"))throw bad();
        if(!kind.equals("build")&&in.containsKey("tech"))throw bad();
        return Collections.unmodifiableMap(map("requestId",rid,"worldEpoch",epoch,"subjects",List.copyOf(ids),"kind",kind,"queuePolicy",policy,"point",p,"targetId",target,"buildType",type,"tech",tech,"stance",stance));
    }
}

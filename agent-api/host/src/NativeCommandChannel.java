import com.corrodinggames.rts.game.n;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.e;
import com.corrodinggames.rts.gameFramework.l;
import com.corrodinggames.rts.gameFramework.w;
import java.lang.reflect.Field;
import java.util.*;

/** B-01 in-process research adapter. Call only on the engine thread. */
public final class NativeCommandChannel {
    public enum Kind { MOVE, STOP, SET_ATTACK_MODE, REPAIR, BUILD, ATTACK, ATTACK_MOVE }
    public enum QueuePolicy { REPLACE, APPEND }
    public static final class Request {
        public final String requestId;
        public final List<Long> subjects;
        public final Kind kind;
        public final QueuePolicy policy;
        public final float x, y;
        public final Long targetId;
        public final String argument;
        public final int tech;
        public Request(String id, List<Long> subjects, Kind kind, QueuePolicy policy,
                       float x, float y, Long targetId, String argument, int tech) {
            this.requestId=id; this.subjects=subjects==null?null:Collections.unmodifiableList(new ArrayList<>(subjects));
            this.kind=kind; this.policy=policy; this.x=x; this.y=y;
            this.targetId=targetId; this.argument=argument; this.tech=tech;
        }
    }
    public static final class Ticket {
        public final Request request;
        final e packet;
        final List<Long> ids;
        final List<Map<String,Object>> before;
        final Map<String,Object> submission;
        Ticket(Request request,e packet,List<Long> ids,List<Map<String,Object>> before,Map<String,Object> submission) {
            this.request=request; this.packet=packet; this.ids=ids; this.before=before; this.submission=submission;
        }
    }
    private final l engine;
    private final n issuer;
    private final Set<String> submittedIds=new HashSet<>();
    private final Field recipients;
    public NativeCommandChannel(l engine,n issuer) throws Exception {
        this.engine=Objects.requireNonNull(engine); this.issuer=Objects.requireNonNull(issuer);
        recipients=e.class.getDeclaredField("v"); recipients.setAccessible(true);
    }
    static Map<String,Object> map(Object... kv) {
        Map<String,Object> out=new LinkedHashMap<>();
        for(int i=0;i<kv.length;i+=2)out.put((String)kv[i],kv[i+1]); return out;
    }
    public static Map<String,Object> state(long id) {
        am u=w.a(id,true);
        if(u==null)return map("id",id,"exists",false);
        Map<String,Object> out=map("id",id,"exists",true,"type",u.r().i(),"team",u.bX.k,
            "dead",u.bV,"removed",u.ej,"x",u.eo,"y",u.ep,"height",u.eq,"hp",u.cu,"complete",u.cm);
        if(u instanceof y) {
            y actor=(y)u; List<Object> queue=new ArrayList<>();
            for(int i=0;i<actor.av();i++) {
                au task=actor.k(i);
                queue.add(map("kind",task.d().name(),"x",task.g(),"y",task.h(),
                    "targetId",task.i()==null?null:task.i().eh,"buildType",task.a()==null?null:task.a().i(),"tech",task.b()));
            }
            out.put("orderable",true); out.put("cannotPlayerOrder",actor.cW()); out.put("movePredicate",actor.aS());
            out.put("stance",actor.P.name()); out.put("movementType",actor.h().name()); out.put("speed_z",actor.z());
            out.put("velocity_cc_cd",Arrays.asList(actor.cc,actor.cd));
            out.put("waypointCount",actor.av()); out.put("waypoints",queue);
            out.put("passiveTargetId",actor.R==null?null:actor.R.eh);
        } else out.put("orderable",false);
        return out;
    }
    private List<Long> packetSubjects(e packet) throws Exception {
        List<Long> ids=new ArrayList<>();
        if(packet!=null)for(Object raw:(List<?>)recipients.get(packet))ids.add(((y)raw).eh);
        return ids;
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    public Ticket submit(Request r) throws Exception {
        if(engine.bX.B&&issuer!=engine.bX.z)throw new IllegalStateException("network_local_player_required");
        if(r==null||r.requestId==null||r.requestId.isBlank()||r.kind==null||r.policy==null)
            throw new IllegalArgumentException("missing request identity/kind/policy");
        if(submittedIds.contains(r.requestId))throw new IllegalArgumentException("duplicate requestId");
        if(r.subjects==null||r.subjects.isEmpty()||r.subjects.contains(null)||r.subjects.stream().anyMatch(id->id<=0))
            throw new IllegalArgumentException("invalid native world IDs");
        if((r.kind==Kind.MOVE||r.kind==Kind.BUILD||r.kind==Kind.ATTACK_MOVE)&&(!Float.isFinite(r.x)||!Float.isFinite(r.y)))
            throw new IllegalArgumentException("non-finite world coordinate");
        if((r.kind==Kind.STOP||r.kind==Kind.SET_ATTACK_MODE)&&r.policy!=QueuePolicy.REPLACE)
            throw new IllegalArgumentException("queue policy has no meaning for this packet control");
        am target=null; as type=null; Object stance=null; Class<?> stanceClass=null;
        if(r.kind==Kind.REPAIR||r.kind==Kind.ATTACK) {
            if(r.targetId==null||(target=w.a(r.targetId,true))==null)throw new IllegalArgumentException("missing target");
        }
        if(r.kind==Kind.BUILD) {
            type=r.argument==null?null:ar.a(r.argument);
            if(type==null||r.tech<1||r.tech>127)throw new IllegalArgumentException("invalid build type/tech");
        }
        if(r.kind==Kind.SET_ATTACK_MODE) {
            stanceClass=Class.forName("com.corrodinggames.rts.game.units.a");
            if(r.argument==null||r.argument.equals("mixed"))throw new IllegalArgumentException("invalid concrete stance");
            stance=Enum.valueOf((Class)stanceClass,r.argument);
        }
        List<Long> ids=new ArrayList<>(new LinkedHashSet<>(r.subjects));
        ArrayList<y> actors=new ArrayList<>(); List<Map<String,Object>> before=new ArrayList<>();
        for(long id:ids) {
            before.add(state(id)); am unit=w.a(id,true);
            if(unit instanceof y)actors.add((y)unit);
        }
        e packet=null; int pendingBefore=engine.cf.b.size();
        // 先校验结构，再入原生队列。
        if(!actors.isEmpty()) {
            packet=engine.cf.b(issuer); packet.p=issuer; packet.a(actors);
            packet.e=r.policy==QueuePolicy.APPEND;
            switch(r.kind) {
                case MOVE: packet.a(r.x,r.y); break;
                case ATTACK: packet.a(target); break;
                case ATTACK_MOVE: packet.b(r.x,r.y); break;
                case STOP: packet.h(); break;
                case SET_ATTACK_MODE: e.class.getMethod("a",stanceClass).invoke(packet,stance); break;
                case REPAIR: packet.b(target); break;
                case BUILD: packet.a(r.x,r.y,type,r.tech); break;
            }
        }
        submittedIds.add(r.requestId);
        Map<String,Object> submission=map("requestId",r.requestId,"kind",r.kind.name(),"queuePolicy",r.policy.name(),
            "point",r.kind==Kind.MOVE||r.kind==Kind.BUILD||r.kind==Kind.ATTACK_MOVE?Arrays.asList(r.x,r.y):null,
            "targetId",r.targetId,"argument",r.argument,"targetTech",r.kind==Kind.BUILD?r.tech:null,
            "requestedIds",r.subjects,"canonicalIds",ids,"packetSubjectIds",packetSubjects(packet),
            "packetCount",packet==null?0:1,"pendingBefore",pendingBefore,"pendingAfter",engine.cf.b.size(),
            "stage",packet==null?"NO_RESOLVED_ORDERABLE_SUBJECT":"CONTROLLER_ENQUEUED",
            "frame",engine.bx,"nativeAcceptance","unknown","effectCompletion","unknown","before",before);
        return new Ticket(r,packet,ids,before,submission);
    }
    void releaseArchivedIdentity(String id){submittedIds.remove(id);}
    static boolean pending(com.corrodinggames.rts.gameFramework.l engine,e packet){return packet!=null&&(engine.cf.b.contains(packet)||engine.cf.c.contains(packet)||engine.cf.d.contains(packet));}
    public Map<String,Object> submitted(Ticket t) { return t.submission; }
    public Map<String,Object> observe(Ticket t,String phase) throws Exception {
        List<Long> retained=packetSubjects(t.packet); List<Object> states=new ArrayList<>();
        boolean pending=pending(engine,t.packet);
        for(long id:t.ids) {
            Map<String,Object> row=state(id);
            row.put("inPacketSubjectList",retained.contains(id)); states.add(row);
        }
        // 原生航点无稳定请求ID。
        return map("requestId",t.request.requestId,"phase",phase,"controllerPending",pending,
            "packetSubjectIds",retained,"frame",engine.bx,"subjects",states,"effectCompletion","unknown",
            "correlationScope","controlled probe submission; snapshots alone cannot prove arbitrary command causality");
    }
}

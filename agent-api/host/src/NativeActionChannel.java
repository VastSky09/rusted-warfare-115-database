import android.graphics.PointF;
import com.corrodinggames.rts.game.n;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.custom.j;
import com.corrodinggames.rts.gameFramework.e;
import com.corrodinggames.rts.gameFramework.l;
import com.corrodinggames.rts.gameFramework.w;
import java.lang.reflect.*;
import java.util.*;

/** Actor-scoped normal-player actions. Internal diagnostics, engine thread, local controller only. */
public final class NativeActionChannel implements NativeCommandLifecycleObserver.Extension {
    final l engine; final n issuer; final NativeCommandLifecycleObserver observer;
    static final Class<?> S=type("com.corrodinggames.rts.game.units.a.s");
    static final Class<?> AID=type("com.corrodinggames.rts.game.units.a.c");
    static final Class<?> WRAP=type("com.corrodinggames.rts.game.units.a.g");
    static final Class<?> FACTORY=type("com.corrodinggames.rts.game.units.d.l");
    static final Class<?> MANAGER=type("com.corrodinggames.rts.game.units.d.k");
    final ArrayDeque<Call> calls=new ArrayDeque<>();
    final IdentityHashMap<Object,Set<String>> itemOrigins=new IdentityHashMap<>();
    final IdentityHashMap<Object,String> itemTokens=new IdentityHashMap<>();
    long itemSerial;
    public static final class Request {
        public final String requestId,worldEpoch,actionId; public final long actorId;
        public final PointF point; public final Long targetId; public final boolean cancel;
        public Request(String requestId,String worldEpoch,long actorId,String actionId,PointF point,Long targetId,boolean cancel){
            this.requestId=requestId;this.worldEpoch=worldEpoch;this.actorId=actorId;this.actionId=actionId;
            this.point=point==null?null:new PointF(point.a,point.b);this.targetId=targetId;this.cancel=cancel;
        }
    }
    static final class Resolved {y presented,actor;Object action,display;String slot,source;}
    static final class Call {Object receiver,arg;String kind,requestId;am actor;Map<String,Object> before;}
    static Map<String,Object> map(Object... kv){return NativeCommandChannel.map(kv);}
    static Class<?> type(String name){try{return Class.forName(name);}catch(Exception ex){throw new IllegalStateException(ex);}}
    static Object call(Object a,String method,Class<?>[] params,Object... args)throws Exception{
        try{return S.getMethod(method,params).invoke(a,args);}catch(InvocationTargetException ex){throw new IllegalStateException("native predicate threw",ex.getCause());}
    }
    static Object call(Object a,String method)throws Exception{return call(a,method,new Class<?>[0]);}
    static String nativeId(Object id)throws Exception{return (String)AID.getMethod("a").invoke(id);}
    static boolean predicate(Object a,String method,am actor)throws Exception{return (Boolean)call(a,method,new Class<?>[]{am.class},actor);}
    static boolean policy(Object a,String method,am actor,boolean flag)throws Exception{return (Boolean)call(a,method,new Class<?>[]{am.class,boolean.class},actor,flag);}
    public NativeActionChannel(l engine,n issuer,NativeCommandLifecycleObserver observer){
        this.engine=engine;this.issuer=issuer;this.observer=observer;observer.thread();
        if(observer.instrumented)for(String cls:List.of("com/corrodinggames/rts/game/units/am","com/corrodinggames/rts/game/units/custom/j","com/corrodinggames/rts/game/units/d/k"))
            if(!"true".equals(System.getProperty("b02.agent.transformed."+cls)))throw new IllegalStateException("required action hooks unavailable: "+cls);
        observer.extensions.add(this);
    }
    List<Resolved> actions(y owner)throws Exception {
        List<Resolved> result=new ArrayList<>();
        List<Object> menu=new ArrayList<>();menu.addAll(owner.N());
        if(owner instanceof j){com.corrodinggames.rts.gameFramework.utility.m delegated=new com.corrodinggames.rts.gameFramework.utility.m();
            com.corrodinggames.rts.game.units.custom.b.m.a((j)owner,delegated,false);menu.addAll(delegated);}
        for(Object a:menu){Resolved r=new Resolved();r.presented=owner;r.display=a;r.action=a;r.actor=owner;r.source="native_N";
            if(WRAP.isInstance(a)){r.action=WRAP.getField("a").get(a);r.actor=(y)WRAP.getField("b").get(a);r.source="native_attachment_delegation";
                r.slot=r.actor.cP==null?null:r.actor.cP.b();}
            result.add(r);
        }return result;
    }
    public static Map<String,Object> cost(Object value)throws Exception {
        if(value==null)return map("known",true,"nativeNull",true,"meaning","no_cost_object");
        Map<String,Object> out=map("known",true,"credits",value.getClass().getMethod("a").invoke(value));
        for(String f:List.of("b","c","d","e","f","g","h","i","j"))out.put(f,value.getClass().getField(f).get(value));
        Object custom=value.getClass().getField("k").get(value);List<Object> resources=new ArrayList<>();
        if(custom!=null)for(Object row:(Iterable<?>)custom.getClass().getField("b").get(custom)){
            Object resource=row.getClass().getField("a").get(row);
            resources.add(map("nativeName",resource.getClass().getMethod("i").invoke(resource),"amount",row.getClass().getField("b").get(row)));}
        out.put("customResources",resources);out.put("nativeText",value.getClass().getMethod("a",boolean.class,boolean.class,int.class,boolean.class).invoke(value,true,true,100,false));
        return out;
    }
    Map<String,Object> describe(Resolved r)throws Exception {
        Object a=r.action;return map("actionId",call(a,"O"),"cancelActionId",nativeId(call(a,"z")),"nativeClass",a.getClass().getName(),
            "name",call(a,"b"),"actionType",call(a,"e").toString(),"displayType",call(a,"f").toString(),"source",r.source,
            "presentedActorId",Long.toString(r.presented.eh),"presentedActorType",r.presented.r().i(),"actualActorId",Long.toString(r.actor.eh),"actualActorType",r.actor.r().i(),"attachmentSlot",r.slot,
            "visible",predicate(a,"b",r.actor),"locked",predicate(a,"g",r.actor),"lockedReason",call(a,"j",new Class<?>[]{am.class},r.actor),
            "availableNow",policy(a,"a",r.actor,false),"availablePredictive",policy(a,"a",r.actor,true),"playerCancel",policy(a,"d",r.actor,true),
            "cost",cost(call(a,"B")),"streamingCost",cost(call(a,"r_")),"producedType",(call(a,"i") instanceof com.corrodinggames.rts.game.units.as produced ? produced.i() : null),
            "parameterPolicy",call(a,"e").toString().equals("targetGround")?"point_required_native_location_predicate; target_unverified":"native_action_type_must_be_supported");
    }
    public Map<String,Object> discover(long actorId)throws Exception {
        observer.thread();am unit=w.a(actorId,true);if(!(unit instanceof y))throw new IllegalArgumentException("not a live orderable actor");
        List<Object> rows=new ArrayList<>();for(Resolved r:actions((y)unit))rows.add(describe(r));
        return map("worldEpoch",observer.worldEpoch,"actorId",Long.toString(actorId),"type",unit.r().i(),"actions",rows,"audience","bridge_internal_diagnostic",
            "limits","runtime N and native selected-attachment delegation; not internal/automatic/editor action enumeration; not authorized Agent projection");
    }
    Resolved resolve(y owner,String id)throws Exception{
        List<Resolved> found=new ArrayList<>();for(Resolved r:actions(owner))if(id.equals(call(r.action,"O")))found.add(r);
        if(found.size()!=1)throw new IllegalArgumentException(found.isEmpty()?"action_not_in_current_player_menu":"ambiguous_action_scope_require_actual_actor");
        Resolved r=found.get(0);Object nativeId=call(r.action,"N");Object nativeResolved=am.class.getMethod("a",AID).invoke(r.actor,nativeId);
        if(nativeResolved!=r.action)throw new IllegalArgumentException("native_actor_resolver_disagrees_with_menu");
        return r;
    }
    void check(Resolved r,Request q)throws Exception {
        Object a=r.action;y actor=r.actor;
        if(S.getMethod("c",am.class,boolean.class).getDeclaringClass()!=a.getClass().getMethod("c",am.class,boolean.class).getDeclaringClass())
            throw new IllegalArgumentException("special_click_interceptor_unverified");
        if(!predicate(a,"b",actor))throw new IllegalArgumentException("native_hidden_action");
        String kind=call(a,"e").toString();
        // UI分支决定包语义。
        if(!Set.of("none","popupQueue","targetGround").contains(kind))throw new IllegalArgumentException("unverified_player_packet_semantics:"+kind);
        if(q.cancel){if(!policy(a,"d",actor,true))throw new IllegalArgumentException("native_player_cancel_policy_false");
            boolean matching=false;if(FACTORY.isInstance(actor))for(Object item:(Iterable<?>)FACTORY.getMethod("dx").invoke(actor))
                if(call(a,"z").equals(item.getClass().getField("j").get(item)))matching=true;
            if(!matching)throw new IllegalArgumentException("no_matching_native_queue_item_for_player_cancel");
            if(q.point!=null||q.targetId!=null)throw new IllegalArgumentException("cancel_has_no_target_parameters");
        }else{
            if(predicate(a,"g",actor))throw new IllegalArgumentException("native_locked_action");
            if(!policy(a,"a",actor,true))throw new IllegalArgumentException("native_unavailable_predictive");
            if(q.targetId!=null)throw new IllegalArgumentException("target_object_player_entry_unverified");
            if(kind.equals("targetGround")){
                if(q.point==null)throw new IllegalArgumentException("point_required");
                if(!(Boolean)y.class.getMethod("a",S,float.class,float.class).invoke(actor,a,q.point.a,q.point.b))throw new IllegalArgumentException("native_location_predicate_false");
            }else if(q.point!=null)throw new IllegalArgumentException("point_not_used_by_this_player_entry");
        }
    }
    public Map<String,Object> submit(Request q)throws Exception {
        observer.thread();if(q==null||q.requestId==null||q.requestId.isBlank()||q.actionId==null||q.actorId<=0)throw new IllegalArgumentException("invalid_request_identity");
        if(!observer.worldEpoch.equals(q.worldEpoch))throw new IllegalArgumentException("world_epoch_mismatch");
        if(observer.requests.containsKey(q.requestId))throw new IllegalArgumentException("duplicate_requestId_in_shared_observer");
        NativeCommandLifecycleObserver.Record record=new NativeCommandLifecycleObserver.Record(q.requestId,List.of(q.actorId));observer.requests.put(q.requestId,record);
        record.action=map("actionId",q.actionId,"presentedActorId",Long.toString(q.actorId),"cancel",q.cancel,"effectCompletion","unknown","handlerObserved",false,"queueOperationObserved",false,"evidenceSequences",new ArrayList<Long>());
        event(record,"adapter_request_received",q.actorId,map("kind","native_action","point",q.point==null?null:Arrays.asList(q.point.a,q.point.b),"targetId",q.targetId),"shared_observer_registry");
        try{
            if(engine.bX.B&&issuer!=engine.bX.z)throw new IllegalStateException("network_local_player_required");
            if(q.point!=null&&(!Float.isFinite(q.point.a)||!Float.isFinite(q.point.b)))throw new IllegalArgumentException("non_finite_point");
            am unit=w.a(q.actorId,true);if(!(unit instanceof y)||unit.bV||unit.ej)throw new IllegalArgumentException("actor_unresolved_or_not_live");
            Resolved r=resolve((y)unit,q.actionId);check(r,q);
            record.action.put("resolved",describe(r));record.action.put("actualActorId",Long.toString(r.actor.eh));
            NativeCommandLifecycleObserver.Subject subject=new NativeCommandLifecycleObserver.Subject();subject.id=r.actor.eh;record.subjects.put(r.actor.eh,subject);
            Object id=call(r.action,call(r.action,"e").toString().equals("targetGround")?"N":"z");
            if(am.class.getMethod("a",AID).invoke(r.actor,id)!=r.action)throw new IllegalArgumentException("packet_action_identity_disagrees_with_resolver");
            e packet=engine.cf.b(issuer);packet.p=issuer;packet.a(new ArrayList<y>(List.of(r.actor)));packet.g=q.cancel;
            e.class.getMethod("a",AID,PointF.class,am.class).invoke(packet,id,q.point,null);
            record.packetId=observer.packetId(packet);observer.packetRequests.put(packet,record);record.stage="CONTROLLER_ENQUEUED";
            event(record,"native_packet_created",r.actor.eh,map("packetId",record.packetId,"actionId",nativeId(id),"point",q.point==null?null:Arrays.asList(q.point.a,q.point.b),"targetId",null),"actual_native_action_packet");
            event(record,"controller_enqueued",r.actor.eh,map("pending",NativeCommandChannel.pending(engine,packet)),"original_controller_pending_membership");
        }catch(Exception ex){record.stage="adapter_rejected";record.action.put("rejection",ex.getMessage());event(record,"adapter_request_rejected",q.actorId,map("error",ex.toString()),"native_player_entry_preconditions");}
        return observer.queryInternal(q.requestId);
    }
    long event(NativeCommandLifecycleObserver.Record r,String fact,long actor,Map<String,Object> data,String source){
        long seq=observer.emit(fact,actor,r==null?null:r.requestId,data,source);
        if(r!=null&&r.action!=null)((List<Long>)r.action.get("evidenceSequences")).add(seq);return seq;
    }
    NativeCommandLifecycleObserver.Record current(){NativeCommandLifecycleObserver.Frame f=observer.packetFrame();return f==null?null:f.record;}
    NativeCommandLifecycleObserver.Record record(String id){return id==null?null:observer.requests.get(id);}
    static am managerActor(Object receiver)throws Exception{Field f=MANAGER.getDeclaredField("a");f.setAccessible(true);return (am)f.get(receiver);}
    String token(Object item){return itemTokens.computeIfAbsent(item,k->"Q-"+(++itemSerial));}
    public Map<String,Object> snapshot(am actor)throws Exception {
        List<Object> queue=new ArrayList<>();if(FACTORY.isInstance(actor))for(Object item:(Iterable<?>)FACTORY.getMethod("dx").invoke(actor)){
            Map<String,Object> row=map("diagnosticItemToken",observer.instrumented?token(item):null);
            for(String field:List.of("a","b","f","k","l","m","n"))row.put(field,item.getClass().getField(field).get(item));
            row.put("actionId",nativeId(item.getClass().getField("j").get(item)));Object point=item.getClass().getField("h").get(item), target=item.getClass().getField("i").get(item);
            row.put("point",point==null?null:Arrays.asList(((PointF)point).a,((PointF)point).b));row.put("targetId",target==null?null:Long.toString(((am)target).eh));
            row.put("cost",cost(item.getClass().getField("c").get(item)));row.put("streamingCost",cost(item.getClass().getField("d").get(item)));queue.add(row);
        }
        return map("id",Long.toString(actor.eh),"type",actor.r().i(),"tech",actor instanceof y?((y)actor).V():null,"queue",queue,
            "credits",actor.bX.o,"energy",actor.cB,"hp",actor.cu,"shield",actor.cx,"ammo",actor.cE,"x",actor.eo,"y",actor.ep,"height",actor.eq,"underwater",actor.Q(),"complete",actor.cm,"dead",actor.bV);
    }
    public void sample(String id,String label)throws Exception {
        observer.thread();NativeCommandLifecycleObserver.Record r=Objects.requireNonNull(record(id));
        Object actual=r.action.get("actualActorId");if(actual==null)return;am actor=w.a(Long.parseLong(actual.toString()),true);
        if(actor==null){event(r,"action_actor_missing",Long.parseLong(actual.toString()),map("label",label),"bounded_action_snapshot");return;}
        Map<String,Object> now=snapshot(actor);Object old=r.action.put("lastSnapshot",now);
        event(r,"action_state_sampled",actor.eh,map("label",label,"before",old,"current",now,"attribution","bounded_snapshot_not_completion"),"bounded_action_snapshot");
    }
    public void enter(Object receiver,String kind,Object argument)throws Exception {
        if(!kind.equals("action_handler")&&!kind.startsWith("production_"))return;
        Call c=new Call();c.receiver=receiver;c.kind=kind;c.arg=argument;c.actor=kind.equals("action_handler")?(am)receiver:managerActor(receiver);
        NativeCommandLifecycleObserver.Record r=current();c.requestId=r==null?null:r.requestId;c.before=snapshot(c.actor);calls.push(c);
        if(kind.equals("action_handler")){
            Object[] args=(Object[])argument;event(r,"native_action_handler_entered",c.actor.eh,map("actionId",call(args[0],"O"),"cancel",args[1],"point",args[2]==null?null:Arrays.asList(((PointF)args[2]).a,((PointF)args[2]).b),"targetId",args[3]==null?null:Long.toString(((am)args[3]).eh)),"native_hook:four_parameter_handler");
            if(r!=null&&r.action!=null){r.action.put("handlerObserved",true);r.subjects.get(c.actor.eh).admission="native_handler_entered_effect_unknown";}
        }
    }
    public void exit(Object receiver,String kind,Object result)throws Exception {
        if(!kind.equals("action_handler")&&!kind.startsWith("production_"))return;
        if(calls.isEmpty()||calls.peek().receiver!=receiver||!calls.peek().kind.equals(kind))throw new IllegalStateException("action callback nesting mismatch");
        Call c=calls.pop();NativeCommandLifecycleObserver.Record r=record(c.requestId);Map<String,Object> after=snapshot(c.actor);
        if(kind.equals("production_operation")){
            Object[] args=(Object[])c.arg;boolean cancel=(Boolean)args[1];
            if(result!=null&&!cancel&&observer.fault==null)itemOrigins.computeIfAbsent(result,k->new LinkedHashSet<>()).add(c.requestId==null?"unregistered_native_source":c.requestId);
            long evidence=event(r,"native_production_operation_returned",c.actor.eh,map("cancel",cancel,"returnedItemToken",result==null?null:token(result),"before",c.before,"after",after,
                "originalRequestCandidates",result==null?List.of():new ArrayList<>(itemOrigins.getOrDefault(result,Set.of())),"meaning","return plus queue/resource delta; not production completion"),"native_hook:d.k.a(s,boolean,PointF,am)");
            if(r!=null&&r.action!=null){r.action.put("queueOperationObserved",true);r.action.put("queueReturnObserved",result!=null);
                r.subjects.get(c.actor.eh).admission=result!=null?"native_queue_item_returned":"native_queue_returned_no_item";r.subjects.get(c.actor.eh).admissionEvent=evidence;}
            if(cancel&&result!=null){Set<String> origins=itemOrigins.getOrDefault(result,Set.of());
                if(r!=null&&r.action!=null){r.action.put("cancelledItemToken",token(result));r.action.put("cancelledRequestCandidates",new ArrayList<>(origins));r.action.put("cancellation","confirmed_native_remove_and_refund_path");}
                for(String id:origins){NativeCommandLifecycleObserver.Record old=record(id);if(old!=null&&old.action!=null){old.action.put("termination",c.requestId==null?"cancelled_by_unregistered_native_source":"cancelled_by_request");old.action.put("interruptedBy",c.requestId);((List<Long>)old.action.get("evidenceSequences")).add(evidence);}}
                itemOrigins.remove(result);
            }
        }else if(kind.equals("production_spawn")){
            Set<String> origins=itemOrigins.getOrDefault(c.arg,Set.of());String id=origins.size()==1?origins.iterator().next():null;NativeCommandLifecycleObserver.Record origin=record(id);
            long seq=event(origin,"native_product_returned",c.actor.eh,map("queueItemToken",token(c.arg),"requestCandidates",new ArrayList<>(origins),"product",result instanceof am?snapshot((am)result):null,"attribution",origins.size()==1?"observed_queue_operation_and_spawn_argument":"ambiguous"),"native_hook:d.k.a(queueItem,float,boolean,float)");
            if(origin!=null&&origin.action!=null&&result instanceof am&&observer.fault==null){origin.action.put("effectCompletion","confirmed_native_product_creation");origin.action.put("productEvidenceSequence",seq);}
        }else event(r,"native_action_handler_returned",c.actor.eh,map("before",c.before,"after",after,"effectCompletion","unknown"),"native_hook:four_parameter_handler");
    }
    public void gap(){itemOrigins.clear();calls.clear();for(NativeCommandLifecycleObserver.Record r:observer.requests.values())if(r.action!=null){r.action.put("effectCompletion","unknown");r.action.put("attribution","ambiguous_observation_gap_or_fault");}}
    public boolean balanced(){return calls.isEmpty();}
}

import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.e;
import com.corrodinggames.rts.gameFramework.l;
import com.corrodinggames.rts.gameFramework.w;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Single engine-thread side table. Internal diagnostics are never the default Agent projection. */
public final class NativeCommandLifecycleObserver {
    static Map<String,Object> map(Object... kv){return NativeCommandChannel.map(kv);}
    static final Set<String> MUTATORS=Set.of("copy_append","append_slot","prepend_slot","clear","advance","advance_context","remove_tail","remove_index","preserve_work");
    final l engine;
    final String worldEpoch;
    final boolean instrumented;
    final Thread engineThread=Thread.currentThread();
    interface Extension { void enter(Object receiver,String kind,Object argument) throws Exception; void exit(Object receiver,String kind,Object result) throws Exception; void gap(); default boolean balanced(){return true;} }
    final List<Extension> extensions=new ArrayList<>();
    final Map<String,Record> requests=new LinkedHashMap<>();
    final IdentityHashMap<e,Record> packetRequests=new IdentityHashMap<>();
    final IdentityHashMap<e,String> packetIds=new IdentityHashMap<>();
    final Map<Long,List<Task>> lineage=new HashMap<>();
    final Map<Long,String> nextSites=new HashMap<>();
    final Map<Long,Map<String,Object>> lastSamples=new HashMap<>();
    final ArrayDeque<Frame> frames=new ArrayDeque<>();
    final List<Map<String,Object>> events=new ArrayList<>();
    final Field recipients;
    long sequence,taskSerial,packetSerial,updateOrdinal,gapCalls;
    String caseId="initial",fault;
    boolean paused;
    static final class Subject {
        long id;String resolution="resolved",admission="unknown";
        boolean dispatchAttempted,filtered;long admissionEvent;
        final List<Task> tasks=new ArrayList<>();final List<String> ambiguities=new ArrayList<>();final List<Long> ambiguityEvents=new ArrayList<>();
    }
    static final class Record {
        NativeCommandChannel.Ticket ticket;final NativeCommandChannel.Request request; final String requestId; final List<Long> inputSubjects;
        Map<String,Object> action,networkEvidence;
        final Map<Long,Subject> subjects=new LinkedHashMap<>();
        String stage="adapter_received",packetId;boolean dispatched;
        Record(NativeCommandChannel.Request request){this.request=request;this.requestId=request.requestId;this.inputSubjects=request.subjects;}
        Record(String id,List<Long> subjects){request=null;requestId=id;inputSubjects=subjects;}
    }
    static final class Task {
        String id,requestId,origin="unattributed_native_task",termination="unknown",certainty="unknown",site;
        long subjectId,addedEvent,removedEvent,executorEvent,assessmentEvent;
        Map<String,Object> payload;boolean moved,hpProgress;
        String effect="unknown",effectClaim="none",interruptedBy;
        final List<Long> effectEvents=new ArrayList<>();
    }
    static final class Frame {
        Object receiver;String kind,site;Object argument;
        long enterEvent;boolean rootMutation;
        List<Map<String,Object>> before;List<Task> tokens;
        e packet;Record record;List<Long> recipientBefore;
    }
    public NativeCommandLifecycleObserver(l engine,String worldEpoch,boolean attach) throws Exception {
        this.engine=Objects.requireNonNull(engine);this.worldEpoch=Objects.requireNonNull(worldEpoch);
        recipients=e.class.getDeclaredField("v");recipients.setAccessible(true);
        instrumented=attach&&"true".equals(System.getProperty("b02.agent.transformed.com/corrodinggames/rts/game/units/y"))
            &&"true".equals(System.getProperty("b02.agent.transformed.com/corrodinggames/rts/gameFramework/e"));
        if(attach&&!instrumented)throw new IllegalStateException("required native hooks unavailable: "+System.getProperty("b02.agent.failure"));
        if(attach){if(NativeCommandLifecycleHooks.active!=null)throw new IllegalStateException("observer already attached");NativeCommandLifecycleHooks.active=this;}
    }
    void thread(){if(Thread.currentThread()!=engineThread)throw new IllegalStateException("engine thread required");}
    public void beginCase(String id){thread();caseId=id;}
    long emit(String fact,Long subject,String requestId,Map<String,Object> data,String source) {
        Map<String,Object> event=map("sequence",++sequence,"worldEpoch",worldEpoch,"caseId",caseId,
            "engineFrame",engine.bx,"localUpdateOrdinal",updateOrdinal,"subjectId",subject==null?null:subject.toString(),
            "requestId",requestId,"fact",fact,"layer",fact.equals("task_termination_assessed")||fact.equals("lineage_unresolved")?"assessment":"observation",
            "source",source,"audience","bridge_internal_diagnostic","data",data);
        events.add(event);return sequence;
    }
    List<Long> members(e packet) throws Exception {
        List<Long> ids=new ArrayList<>();for(Object raw:(List<?>)recipients.get(packet))ids.add(((y)raw).eh);return ids;
    }
    String packetId(e packet){return packetIds.computeIfAbsent(packet,p->"P-"+(++packetSerial));}
    static Map<String,Object> taskPayload(au task) {
        am target=task.i();return map("kind",task.d().name(),"x",task.g(),"y",task.h(),
            "targetId",target==null?null:Long.toString(target.eh),"buildType",task.a()==null?null:task.a().i(),"tech",task.b());
    }
    static List<Map<String,Object>> queue(y actor) {
        List<Map<String,Object>> out=new ArrayList<>();for(int i=0;i<actor.av();i++)out.add(taskPayload(actor.k(i)));return out;
    }
    static boolean samePayload(Map<String,Object> a,Map<String,Object> b) {
        if(!Objects.equals(a.get("kind"),b.get("kind"))||!Objects.equals(a.get("targetId"),b.get("targetId"))||!Objects.equals(a.get("buildType"),b.get("buildType"))||!Objects.equals(a.get("tech"),b.get("tech")))return false;
        return a.get("targetId")!=null||(Objects.equals(a.get("x"),b.get("x"))&&Objects.equals(a.get("y"),b.get("y")));
    }
    Task unknownTask(long actor,Map<String,Object> payload) {
        Task task=new Task();task.id="T-"+(++taskSerial);task.subjectId=actor;task.payload=payload;return task;
    }
    void ambiguous(long actor,String why) {
        for(Record r:requests.values()){Subject s=r.subjects.get(actor);if(s!=null&&!s.ambiguities.contains(why))s.ambiguities.add(why);}
    }
    void loseLineage(y actor,String why) {
        List<Task> old=lineage.getOrDefault(actor.eh,List.of());
        List<String> affected=new ArrayList<>();for(Task task:old)if(task.requestId!=null&&task.termination.equals("unknown"))affected.add(task.id);
        long evidence=emit("lineage_unresolved",actor.eh,null,map("reason",why,"affectedTaskTokens",affected,"visibleQueue",queue(actor)),"bounded_state_reconciliation");
        for(Task task:old)if(task.requestId!=null&&task.termination.equals("unknown")){
            task.termination="lineage_lost";task.certainty="unknown";task.effect="ambiguous";Subject subject=requests.get(task.requestId).subjects.get(actor.eh);
            if(!subject.ambiguities.contains(why))subject.ambiguities.add(why);subject.ambiguityEvents.add(evidence);
        }
        List<Task> reset=new ArrayList<>();for(Map<String,Object> p:queue(actor))reset.add(unknownTask(actor.eh,p));lineage.put(actor.eh,reset);
    }
    void sync(y actor) {
        List<Map<String,Object>> actual=queue(actor);List<Task> known=lineage.get(actor.eh);
        if(known==null){List<Task> initial=new ArrayList<>();for(Map<String,Object> p:actual)initial.add(unknownTask(actor.eh,p));lineage.put(actor.eh,initial);return;}
        boolean okay=known.size()==actual.size();
        if(okay)for(int i=0;i<known.size();i++)if(!samePayload(known.get(i).payload,actual.get(i))){okay=false;break;}
        if(!okay)loseLineage(actor,"unobserved_queue_or_parameter_change");
    }
    public NativeCommandChannel.Ticket submit(NativeCommandChannel channel,NativeCommandChannel.Request request) throws Exception {
        thread();if(requests.containsKey(request.requestId)){
            emit("duplicate_request_rejected",null,request.requestId,map("policy","reject_within_this_observer_process"),"adapter");
            throw new IllegalArgumentException("duplicate requestId in world scope");
        }
        Record record=new Record(request);requests.put(request.requestId,record);
        emit("adapter_request_received",null,request.requestId,map("kind",request.kind.name(),"queuePolicy",request.policy.name()),"observer_wrapper");
        try {
            NativeCommandChannel.Ticket ticket=channel.submit(request);record.ticket=ticket;
            for(long id:ticket.ids){Subject s=new Subject();s.id=id;am unit=w.a(id,true);
                s.resolution=unit==null?"unresolved_id":unit instanceof y?"resolved":"not_orderable";record.subjects.put(id,s);
                if(unit instanceof y)sync((y)unit);
                emit("subject_resolved",id,request.requestId,map("resolution",s.resolution),"adapter_post_submit");
            }
            record.stage=(String)ticket.submission.get("stage");
            if(ticket.packet!=null){record.packetId=packetId(ticket.packet);packetRequests.put(ticket.packet,record);
                emit("native_packet_created",null,request.requestId,map("packetId",record.packetId,"members",members(ticket.packet)),"adapter_returned_actual_packet");
                emit("controller_enqueued",null,request.requestId,map("packetId",record.packetId,"pending",NativeCommandChannel.pending(engine,ticket.packet)),"original_controller_pending_membership");}
            return ticket;
        }catch(Exception failure){record.stage="adapter_rejected";emit("adapter_request_rejected",null,request.requestId,map("error",failure.toString()),"adapter");throw failure;}
    }
    Frame packetFrame(){for(Frame frame:frames)if(frame.kind.equals("dispatch"))return frame;return null;}
    void site(Object receiver,String site){if(paused){gapCalls++;return;}if(receiver instanceof y)nextSites.put(((y)receiver).eh,site);}
    void enter(Object receiver,String kind,Object argument) throws Exception {
        thread();if(paused){gapCalls++;return;}
        for(Extension x:extensions)x.enter(receiver,kind,argument);
        if(kind.startsWith("action_")||kind.startsWith("production_"))return;
        Frame frame=new Frame();frame.receiver=receiver;frame.kind=kind;frame.argument=argument;
        if(receiver instanceof e){e packet=(e)receiver;frame.packet=packet;frame.record=packetRequests.get(packet);
            if(kind.equals("dispatch")){
                frame.recipientBefore=members(packet);String id=frame.record==null?null:frame.record.requestId;
                frame.enterEvent=emit("native_dispatch_entered",null,id,map("packetId",packetId(packet),"members",frame.recipientBefore,"origin",id==null?"unregistered_native_source":"registered_request","nativeIssuer",packet.p==null?null:packet.p.k,"scheduledFrame",packet.c,"networked",engine.bX.B),"native_hook:e.k");
                if(frame.record!=null)frame.record.stage="native_dispatch_entered";
            }
        }else if(receiver instanceof y){y actor=(y)receiver;frame.site=nextSites.remove(actor.eh);
            if(lineage.containsKey(actor.eh)) {
                // 嵌套仅解释最外层。
                frame.rootMutation=MUTATORS.contains(kind)&&frames.stream().noneMatch(f->f.receiver==receiver&&MUTATORS.contains(f.kind));
                if(frame.rootMutation){sync(actor);frame.before=queue(actor);frame.tokens=new ArrayList<>(lineage.get(actor.eh));}
                if(kind.startsWith("executor_")){
                    sync(actor);List<Task> tasks=lineage.get(actor.eh);Task task=tasks.isEmpty()?null:tasks.get(0);
                    if(task!=null&&task.executorEvent==0){task.executorEvent=emit("native_executor_entered",actor.eh,task.requestId,map("taskToken",task.id,"executor",kind,"payload",task.payload),"native_hook:units.y");}
                }
                if(kind.equals("validate")){Frame packet=packetFrame();if(packet!=null&&packet.record!=null){Subject s=packet.record.subjects.get(actor.eh);if(s!=null)s.dispatchAttempted=true;}
                    frame.enterEvent=emit("native_assignment_attempt",actor.eh,packet==null||packet.record==null?null:packet.record.requestId,
                        map("payload",argument instanceof au?taskPayload((au)argument):null),"native_hook:y.a(au,boolean)");}
            }
        }
        frames.push(frame);
    }
    void exit(Object receiver,String kind,Object result) throws Exception {
        thread();if(paused){gapCalls++;return;}
        for(Extension x:extensions)x.exit(receiver,kind,result);
        if(kind.startsWith("action_")||kind.startsWith("production_"))return;
        if(frames.isEmpty()||frames.peek().receiver!=receiver||!frames.peek().kind.equals(kind)){coverageFault("native hook nesting mismatch");return;}
        Frame frame=frames.pop();
        if(receiver instanceof y&&lineage.containsKey(((y)receiver).eh)){
            y actor=(y)receiver;
            if(kind.equals("validate")){
                Frame packet=packetFrame();Record r=packet==null?null:packet.record;
                long evidence=emit("native_waypoint_validation_returned",actor.eh,r==null?null:r.requestId,map("acceptedByThisPredicate",result),"native_hook:y.a(au,boolean)");
                if(Boolean.FALSE.equals(result)&&r!=null){r.subjects.get(actor.eh).admission="rejected_native_waypoint_validation";r.subjects.get(actor.eh).admissionEvent=evidence;}
            }
            if(frame.rootMutation)mutation(actor,frame,result);
        }
        if(kind.equals("packet_resolve"))emit("native_packet_resolution_finished",null,frame.record==null?null:frame.record.requestId,map("members",members(frame.packet)),"native_hook:e.i");
        if(kind.equals("dispatch")){
            List<Long> after=members(frame.packet);Record r=frame.record;
            if(r!=null){r.dispatched=true;r.stage="native_dispatch_returned";
                for(Subject s:r.subjects.values())if(s.resolution.equals("resolved")&&!after.contains(s.id)){
                    s.filtered=true;s.admission="filtered_native_subject_list";
                    s.admissionEvent=emit("subject_filtered",s.id,r.requestId,map("packetId",r.packetId,"reason","native_filter_specific_reason_not_inferred"),"native_packet_membership_before_after");
                }
            }
            emit("native_dispatch_returned",null,r==null?null:r.requestId,map("packetId",packetId(frame.packet),"members",after),"native_hook:e.k");
        }
    }
    void mutation(y actor,Frame f,Object result) throws Exception {
        List<Map<String,Object>> after=queue(actor);Frame context=packetFrame();Record r=context==null?null:context.record;
        String requestId=r==null?null:r.requestId;List<Task> tokens=new ArrayList<>(f.tokens);
        long event=emit("native_queue_mutation",actor.eh,requestId,map("method",f.kind,"callsite",f.site,
            "before",f.before,"after",after),"native_hook:units.y");
        if(f.kind.equals("copy_append")){
            if(after.size()==f.before.size()+1){
                Task task=unknownTask(actor.eh,after.get(after.size()-1));task.addedEvent=event;
                if(r!=null){task.requestId=requestId;task.origin="registered_packet_copy_event";Subject s=r.subjects.get(actor.eh);s.admission="waypoint_added";s.admissionEvent=event;s.tasks.add(task);}
                tokens.add(task);emit("waypoint_added",actor.eh,requestId,map("taskToken",task.id,"packetId",context==null?null:packetId(context.packet),"payload",task.payload,"allocationGeneration",taskSerial),"native_copy_append_return");
            }else if(after.size()==29&&f.before.size()==29){
                long evidence=emit("assignment_no_visible_add",actor.eh,requestId,map("queueCapacityObserved",29),"native_copy_append_return");
                if(r!=null){r.subjects.get(actor.eh).admission="no_visible_add_capacity_29";r.subjects.get(actor.eh).admissionEvent=evidence;}
            }else{loseLineage(actor,"unexpected_copy_append_shape");return;}
        }else if(f.kind.equals("clear")&&after.isEmpty()){
            if(r!=null&&context.packet.o&&r.subjects.containsKey(actor.eh)){
                r.subjects.get(actor.eh).admission="native_stop_clear_observed";
                r.subjects.get(actor.eh).admissionEvent=emit("native_stop_clear_observed",actor.eh,requestId,map("oldVisibleTaskCount",f.before.size()),"native_clear_under_stop_packet");
            }
            for(Task task:tokens)removed(task,f,context,actor,event);tokens.clear();
        }else if((f.kind.equals("advance")||f.kind.equals("advance_context"))&&after.size()==f.before.size()-1){
            if(!tokens.isEmpty())removed(tokens.remove(0),f,context,actor,event);
        }else if(f.kind.equals("remove_tail")&&after.size()==f.before.size()-1){
            if(!tokens.isEmpty())removed(tokens.remove(tokens.size()-1),f,context,actor,event);
        }else if(after.size()!=f.before.size()||!after.equals(f.before)){
            loseLineage(actor,"unsupported_or_external_queue_mutator:"+f.kind);return;
        }
        lineage.put(actor.eh,tokens);sync(actor);
    }
    void removed(Task task,Frame f,Frame context,y actor,long event) {
        am goal=target(task);
        task.removedEvent=emit("task_removed",actor.eh,task.requestId,map("taskToken",task.id,"mutator",f.kind,"callsite",f.site,
            "queueMutationEvidence",event,"triggeringPacketId",context==null?null:packetId(context.packet),
            "actorPoint",Arrays.asList(actor.eo,actor.ep),"targetState",goal==null?null:map("id",Long.toString(goal.eh),"hp",goal.cu,"maxHP",goal.cv,"complete",goal.cm,"dead",goal.bV)),"native_mutator_exit_and_event_lineage");
        task.site=f.site;task.termination="task_removed_unresolved";task.certainty="unknown";
        if(context!=null&&context.packet.o){task.termination=context.record==null?"stopped_by_unregistered_packet":"stopped_by_request";
            task.interruptedBy=context.record==null?null:context.record.requestId;task.certainty="confirmed_native_call_context";
        }else if(context!=null&&context.packet.j!=null&&!context.packet.e&&!context.packet.f){
            task.termination=context.record==null?"replaced_by_unregistered_packet":"replaced_by_request";
            task.interruptedBy=context.record==null?null:context.record.requestId;task.certainty="confirmed_native_call_context";
        }else if("executor_repair/ay/1".equals(f.site)&&"repair".equals(task.payload.get("kind"))){
            task.termination="rejected_incompatible_repair_target";task.certainty="confirmed_pinned_native_branch";
        }else if("executor_move/ax/4".equals(f.site)&&"move".equals(task.payload.get("kind"))){
            task.termination="native_move_goal_reached";task.certainty="confirmed_pinned_native_branch";task.effect="confirmed_in_observed_path";task.effectClaim="native_move_goal_branch_not_exact_physical_stop";
        }else if(Set.of("executor_repair/ay/8","executor_repair/ax/3").contains(f.site==null?"":f.site)&&"repair".equals(task.payload.get("kind"))){
            am target=target(task);if(target!=null&&target.cu>=target.cv&&target.cm>=1){task.termination="native_repair_goal_reached";task.certainty="confirmed_pinned_native_branch_and_target_state";task.effect="confirmed_in_observed_path";task.effectClaim="repair_target_full_not_exclusive_healer_credit";}
        }
        task.assessmentEvent=emit("task_termination_assessed",actor.eh,task.requestId,map("taskToken",task.id,"termination",task.termination,
            "certainty",task.certainty,"interruptedBy",task.interruptedBy,"effectCompletion",task.effect,"effectClaim",task.effectClaim,
            "evidenceSequences",Arrays.asList(event,task.removedEvent)),"side_table_assessment_with_pinned_branch_map");
    }
    static am target(Task task){Object id=task.payload.get("targetId");return id==null?null:w.a(Long.parseLong(id.toString()),true);}
    public void drain() {
        thread();emit("controller_drain_entered",null,null,map("pendingCount",engine.cf.b.size()),"observer_boundary");
        try{engine.cf.c();}catch(Throwable ex){coverageFault("native controller threw "+ex);throw ex;}
        finally{if(!frames.isEmpty()||extensions.stream().anyMatch(x->!x.balanced()))coverageFault("unbalanced native return (possibly exception)");frames.clear();nextSites.clear();}
        emit("controller_drain_returned",null,null,map("pendingCount",engine.cf.b.size()),"observer_boundary");
    }
    public void update(y actor,float delta) {
        thread();sync(actor);List<Task> beforeTokens=new ArrayList<>(lineage.get(actor.eh));
        Task current=beforeTokens.isEmpty()?null:beforeTokens.get(0);float x=actor.eo,yy=actor.ep;
        am target=current==null?null:target(current);float hp=target==null?Float.NaN:target.cu;
        updateOrdinal++;
        try{actor.a(delta);}catch(Throwable ex){coverageFault("native unit update threw "+ex);throw ex;}
        finally{if(!frames.isEmpty()||extensions.stream().anyMatch(extension->!extension.balanced()))coverageFault("unbalanced update hooks");frames.clear();nextSites.clear();}
        sync(actor);List<Task> remaining=lineage.get(actor.eh);
        if(actor.eo!=x||actor.ep!=yy){
            List<String> candidates=new ArrayList<>();if(current!=null)candidates.add(current.id);
            if(!remaining.isEmpty()&&remaining.get(0)!=current)candidates.add(remaining.get(0).id);
            long event=emit("position_changed",actor.eh,current==null?null:current.requestId,map("before",Arrays.asList(x,yy),"after",Arrays.asList(actor.eo,actor.ep),
                "candidateTaskTokens",candidates,"attribution","bounded_update_interval_not_exclusive_causality"),"native_unit_update_before_after");
            if(current!=null){current.moved=true;current.effectEvents.add(event);}
        }
        if(target!=null&&target.cu!=hp){long event=emit("target_hp_changed",actor.eh,current.requestId,map("targetId",Long.toString(target.eh),"before",hp,"after",target.cu,
            "taskToken",current.id,"attribution","bounded_update_interval; other healers/global ticks not universally excluded"),"native_unit_update_before_after");
            current.hpProgress|=target.cu>hp;current.effectEvents.add(event);}
    }
    public void sample(long subjectId,String label) {
        thread();am u=w.a(subjectId,true);if(u instanceof y)sync((y)u);
        Map<String,Object> now=NativeCommandChannel.state(subjectId);Map<String,Object> old=lastSamples.put(subjectId,now);
        emit("subject_snapshot",subjectId,null,map("label",label,"before",old,"current",now),"bounded_snapshot");
    }
    public void pauseCapture(String reason) {
        thread();if(!frames.isEmpty())throw new IllegalStateException("pause only outside native calls");
        emit("observation_gap_started",null,null,map("reason",reason),"observer_capture_gate");paused=true;for(Extension x:extensions)x.gap();
        for(long id:new ArrayList<>(lineage.keySet())){am u=w.a(id,true);if(u instanceof y)loseLineage((y)u,"observation_gap");}
    }
    public void resumeCapture() {
        thread();paused=false;
        for(long id:new ArrayList<>(lineage.keySet())){am u=w.a(id,true);if(u instanceof y){loseLineage((y)u,"observation_gap");}}
        emit("observation_gap_ended",null,null,map("suppressedHookCalls",gapCalls),"observer_capture_gate");
    }
    void coverageFault(String why){fault=why;for(Extension x:extensions)x.gap();frames.clear();nextSites.clear();for(long id:lineage.keySet())ambiguous(id,"observer_coverage_fault");
        emit("observer_coverage_fault",null,null,map("reason",why),"observer_safety_boundary");}
    Map<String,Object> taskView(Task task){return map("taskToken",task.id,"origin",task.origin,"payload",new LinkedHashMap<>(task.payload),"addedEvent",task.addedEvent,
        "executorEvent",task.executorEvent,"removedEvent",task.removedEvent,"assessmentEvent",task.assessmentEvent,
        "termination",fault==null?task.termination:"unresolved_observer_fault","certainty",fault==null?task.certainty:"unknown",
        "nativeCallsite",task.site,"interruptedBy",task.interruptedBy,"positionProgressObserved",task.moved,"hpProgressObserved",task.hpProgress,
        "effectCompletion",fault==null?task.effect:"unknown","effectClaim",task.effectClaim,"effectEventSequences",new ArrayList<>(task.effectEvents));}
    public Map<String,Object> queryInternal(String requestId) {
        thread();Record r=Objects.requireNonNull(requests.get(requestId),"unknown requestId");List<Object> subjects=new ArrayList<>();
        for(Subject s:r.subjects.values()){
            List<Object> tasks=new ArrayList<>();for(Task t:s.tasks)tasks.add(taskView(t));
            subjects.add(map("subjectId",Long.toString(s.id),"resolution",s.resolution,"admission",s.admission,"admissionEvidenceSequence",s.admissionEvent,
                "waypointAssignmentAttemptObserved",s.dispatchAttempted,"filtered",s.filtered,"tasks",tasks,"ambiguities",new ArrayList<>(s.ambiguities),"ambiguityEvidenceSequences",new ArrayList<>(s.ambiguityEvents)));
        }
        Map<String,Object> action=r.action==null?null:new LinkedHashMap<>(r.action);
        if(action!=null&&fault!=null){action.put("effectCompletion","unknown");action.put("attribution","unresolved_observer_fault");}
        return map("networkAttribution",r.networkEvidence==null?null:frozenCopy(r.networkEvidence),"action",action==null?null:frozenCopy(action),"requestId",requestId,"worldEpoch",worldEpoch,"packetId",r.packetId,"stage",r.stage,"subjects",subjects,
            "audience","bridge_internal_diagnostic","observerFault",fault,"instrumented",instrumented,
            "scope","single process; pinned e/y paths and local updates; no durable idempotency or exhaustive direct-field-write coverage");
    }
    public Map<String,Object> queryAgent(String requestId) {
        thread();Record r=Objects.requireNonNull(requests.get(requestId),"unknown requestId");List<Object> subjects=new ArrayList<>();
        for(long id:new LinkedHashSet<>(r.inputSubjects))subjects.add(map("subjectId",Long.toString(id),"effectCompletion","unknown","details","withheld_without_authorized_visibility_projection"));
        return map("requestId",requestId,"worldEpoch",worldEpoch,"adapterReceived",true,"submissionRecorded",r.ticket!=null||r.packetId!=null,
            "audience","agent_safe_default","subjects",subjects,"limitations","no diagnostic facts exported; trusted ownership/visibility policy remains future integration");
    }
    static Object frozenCopy(Object value){
        if(value instanceof Map){Map<String,Object> result=new LinkedHashMap<>();for(Object entry:((Map<?,?>)value).entrySet()){
            Map.Entry<?,?> pair=(Map.Entry<?,?>)entry;result.put(pair.getKey().toString(),frozenCopy(pair.getValue()));}return Collections.unmodifiableMap(result);}
        if(value instanceof Collection){List<Object> result=new ArrayList<>();for(Object item:(Collection<?>)value)result.add(frozenCopy(item));return Collections.unmodifiableList(result);}
        return value;
    }
    public List<Object> evidenceFor(String requestId){
        thread();if(!requests.containsKey(requestId))throw new IllegalArgumentException("unknown requestId");
        Set<Long> related=new HashSet<>();for(Subject subject:requests.get(requestId).subjects.values())related.addAll(subject.ambiguityEvents);
        if(requests.get(requestId).action!=null)related.addAll((List<Long>)requests.get(requestId).action.get("evidenceSequences"));
        List<Object> selected=new ArrayList<>();for(Map<String,Object> event:events)if(requestId.equals(event.get("requestId"))||related.contains((Long)event.get("sequence")))selected.add(frozenCopy(event));
        return Collections.unmodifiableList(selected);
    }
    public void writeEvents(Path path) throws Exception {
        List<String> lines=new ArrayList<>();for(Map<String,Object> event:events)lines.add(NativeAgentJson.stringify(event));
        Files.write(path,lines,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
    }
}

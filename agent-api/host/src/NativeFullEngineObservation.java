import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.w;
import java.util.*;

/** Bounded original-frame progress samples; concurrent native causes remain possible. */
public final class NativeFullEngineObservation implements NativeCommandLifecycleObserver.Extension {
    final NativeCommandLifecycleObserver observer;
    final Map<String,Map<String,Object>> pendingLatency=new LinkedHashMap<>();
    final List<Object> latencies=new ArrayList<>();
    final List<Object> terminalCoreObservations=new ArrayList<>();
    static final class Before {y actor;NativeCommandLifecycleObserver.Task task;float x,y,hp;am target;}
    final List<Before> samples=new ArrayList<>();
    public NativeFullEngineObservation(NativeCommandLifecycleObserver observer){this.observer=observer;observer.extensions.add(this);}
    public void submitted(String id,long start,long outerCalls){pendingLatency.put(id,NativeCommandChannel.map("submittedNanos",start,"submittedFrame",observer.engine.bx,"submittedOuterCall",outerCalls));}
    public void enter(Object receiver,String kind,Object arg){
        if(kind.equals("dispatch")){
            NativeCommandLifecycleObserver.Record r=observer.packetRequests.get(receiver);Map<String,Object> start=r==null?null:pendingLatency.remove(r.requestId);
            if(start!=null)latencies.add(NativeCommandChannel.map("requestId",r.requestId,"submittedFrame",start.get("submittedFrame"),"dispatchFrame",observer.engine.bx,
                "logicFrameDelay",observer.engine.bx-((Number)start.get("submittedFrame")).intValue(),"outerCallDelay",NativeEngineTrace.counts.getOrDefault("engine_frame",0L)-((Number)start.get("submittedOuterCall")).longValue(),
                "wallNanos",System.nanoTime()-((Number)start.get("submittedNanos")).longValue(),"scope","adapter submission to original e.k entry; not effect latency"));
        }
        if(!kind.equals("engine_core")||observer.engine.bx%30!=0||observer.fault!=null)return;
        samples.clear();for(Map.Entry<Long,List<NativeCommandLifecycleObserver.Task>> e:observer.lineage.entrySet())if(!e.getValue().isEmpty()){
            NativeCommandLifecycleObserver.Task task=e.getValue().get(0);am unit=w.a(e.getKey(),true);
            if(task.requestId==null||!(unit instanceof y))continue;
            Before b=new Before();b.actor=(y)unit;b.task=task;b.x=unit.eo;b.y=unit.ep;b.target=NativeCommandLifecycleObserver.target(task);b.hp=b.target==null?Float.NaN:b.target.cu;samples.add(b);
        }
    }
    public void exit(Object receiver,String kind,Object result){
        if(!kind.equals("engine_core"))return;
        // 终态只读记录到core边界，最多四条，不改变外层调度或原生胜负。
        if((observer.engine.dq||observer.engine.dt)&&terminalCoreObservations.size()<4)
            terminalCoreObservations.add(NativeCommandChannel.map("frame",observer.engine.bx,"gameTimeMs",observer.engine.by,
                "outerOrdinal",NativeEngineTrace.counts.getOrDefault("engine_frame",0L),"dq",observer.engine.dq,"dt",observer.engine.dt));
        for(Before b:samples){
            if(b.actor.eo!=b.x||b.actor.ep!=b.y){b.task.moved=true;long event=observer.emit("full_frame_position_progress",b.actor.eh,b.task.requestId,
                NativeCommandChannel.map("taskToken",b.task.id,"before",Arrays.asList(b.x,b.y),"after",Arrays.asList(b.actor.eo,b.actor.ep),"attribution","bounded_native_frame_not_exclusive_cause"),"original_full_core_before_after_sample_every_30_frames");b.task.effectEvents.add(event);}
            if(b.target!=null&&b.target.cu!=b.hp){b.task.hpProgress|=b.target.cu>b.hp;long event=observer.emit("full_frame_target_hp_progress",b.actor.eh,b.task.requestId,
                NativeCommandChannel.map("taskToken",b.task.id,"targetId",Long.toString(b.target.eh),"before",b.hp,"after",b.target.cu,"attribution","bounded_native_frame_other_causes_not_excluded"),"original_full_core_before_after_sample_every_30_frames");b.task.effectEvents.add(event);}
        }samples.clear();
    }
    public void gap(){samples.clear();}
    public boolean balanced(){return samples.isEmpty();}
}

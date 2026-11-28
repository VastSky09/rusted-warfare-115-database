import com.corrodinggames.rts.game.n;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.game.units.custom.j;
import com.corrodinggames.rts.gameFramework.l;
import com.corrodinggames.rts.gameFramework.w;
import java.util.*;

/** Explicit public DTOs; no diagnostic map is returned to a client. */
public final class NativePlayerProjection {
    final l engine;final Thread owner=Thread.currentThread();
    NativePlayerProjection(l engine){this.engine=engine;}
    void thread(){if(Thread.currentThread()!=owner)throw new IllegalStateException("engine thread required");}
    static Map<String,Object> map(Object...kv){return NativeCommandChannel.map(kv);}
    boolean visible(am u,n viewer){
        thread();if(u==null||viewer==null||u.bX==null||u.bV||u.ej||u.cN!=null||u.cO!=null||u.cP!=null)return false;
        boolean own=u.bX==viewer;if(!own&&!u.cg())return false;
        if(u instanceof j){j custom=(j)u;if(custom.x==null||custom.y==null||(custom.x.Z!=null&&!custom.x.Z.read(custom)))return false;}
        if(engine.bL==null||(!own&&engine.bL.E&&viewer.N==null))return false;
        return u.d(viewer);
    }
    am owned(long id,n viewer){thread();am u=w.a(id,true);return u!=null&&u.bX==viewer&&visible(u,viewer)?u:null;}
    am visibleObject(long id,n viewer){thread();am u=w.a(id,true);return visible(u,viewer)?u:null;}
    Map<String,Object> basic(am u){return map("id",Long.toString(u.eh),"type",u.r().i(),"playerId",Integer.toString(u.bX.k),"x",u.eo,"y",u.ep,"hp",(int)Math.ceil(u.cu),"maxHp",(int)u.cv);}
    Map<String,Object> unit(am u,n viewer)throws Exception {
        thread();Map<String,Object> out=basic(u);out.put("complete",u.cm);out.put("tech",u instanceof y?((y)u).V():null);
        List<Object> tasks=new ArrayList<>();if(u instanceof y){y actor=(y)u;for(int k=0;k<actor.av();k++){
            au task=actor.k(k);Map<String,Object> row=map("kind",task.d().name());
            if(task.i()==null&&Set.of("move","build","attackMove").contains(task.d().name()))row.put("point",map("x",task.g(),"y",task.h()));
            else if(visible(task.i(),viewer))row.put("targetId",Long.toString(task.i().eh));
            tasks.add(row);
        }}out.put("waypoints",tasks);
        List<Object> queue=new ArrayList<>();if(NativeActionChannel.FACTORY.isInstance(u))for(Object item:(Iterable<?>)NativeActionChannel.FACTORY.getMethod("dx").invoke(u))
            queue.add(map("actionId",NativeActionChannel.nativeId(item.getClass().getField("j").get(item)),"count",item.getClass().getField("a").get(item),"progress",Math.max(0f,Math.min(1f,((Number)item.getClass().getField("m").get(item)).floatValue()))));
        out.put("productionQueue",queue);return out;
    }
    Map<String,Object> observe(n viewer,String epoch)throws Exception {
        thread();List<Object> own=new ArrayList<>(),enemy=new ArrayList<>(),ally=new ArrayList<>(),neutral=new ArrayList<>();for(am u:am.bE.a())if(visible(u,viewer)){
            if(u.bX==viewer)own.add(unit(u,viewer));else if(viewer.c(u.bX))enemy.add(basic(u));else if(viewer.d(u.bX))ally.add(basic(u));else neutral.add(basic(u));
        }
        return map("worldEpoch",epoch,"playerId",Integer.toString(viewer.k),"frame",engine.bx,"gameTimeMs",engine.by,"resources",map("credits",(int)viewer.o,"creditsSemantics","actual_balance_integer_precision"),
            "ownedUnits",own,"visibleEnemies",enemy,"visibleAllies",ally,"visibleNeutral",neutral,
            "enemyHistory","not_supported","transportAttachmentProjectionSupported",false);
    }
    Map<String,Object> staticMap(String epoch){
        thread();List<Object> spots=new ArrayList<>();for(Object v:engine.bL.A){android.graphics.Point p=(android.graphics.Point)v;android.graphics.PointF xy=engine.bL.a(p);spots.add(map("x",xy.a+engine.bL.n/2f,"y",xy.b+engine.bL.o/2f));}
        return map("worldEpoch",epoch,"width",engine.bL.i(),"height",engine.bL.j(),"metalSpots",spots,"source","original_static_map_resource_tiles","dynamicObjectsIncluded",false);
    }
    static Map<String,Object> cost(Map<String,Object> nativeCost){
        if(Boolean.TRUE.equals(nativeCost.get("nativeNull")))return map("known",true,"credits",0,"energy",0,"hp",0,"shield",0,"ammo",0,"customResources",List.of());
        return map("known",nativeCost.get("known"),"credits",nativeCost.get("credits"),"energy",nativeCost.get("c"),"hp",nativeCost.get("d"),"shield",nativeCost.get("e"),"ammo",nativeCost.get("f"),"customResources",nativeCost.get("customResources"));
    }
    Map<String,Object> actions(y actor,n viewer,NativeActionChannel channel,String epoch)throws Exception {
        thread();List<Object> rows=new ArrayList<>();for(NativeActionChannel.Resolved r:channel.actions(actor)){
            if(r.actor.bX!=viewer)continue;Map<String,Object> raw=channel.describe(r);if(!Boolean.TRUE.equals(raw.get("visible")))continue;
            String kind=(String)raw.get("actionType");boolean interceptor=NativeActionChannel.S.getMethod("c",am.class,boolean.class).getDeclaringClass()!=r.action.getClass().getMethod("c",am.class,boolean.class).getDeclaringClass();
            boolean supported=!interceptor&&Set.of("none","popupQueue","targetGround").contains(kind);
            try{channel.resolve(actor,(String)raw.get("actionId"));}catch(IllegalArgumentException failure){supported=false;}
            rows.add(map("actionId",raw.get("actionId"),"name",raw.get("name"),"actionType",kind,"displayType",raw.get("displayType"),"producedType",raw.get("producedType"),
                "visible",true,"locked",raw.get("locked"),"available",raw.get("availableNow"),"playerCancel",raw.get("playerCancel"),
                "cost",cost((Map<String,Object>)raw.get("cost")),"streamingCost",cost((Map<String,Object>)raw.get("streamingCost")),
                "supported",supported,"supportReason",supported?"verified_player_packet_route":"player_route_unverified",
                "buildType",kind.equals("placeBuilding")?raw.get("producedType"):null,"buildTech",NativeActionChannel.call(r.action,"t"),"commandRoute",kind.equals("placeBuilding")?"build":null,
                "parameters",map("point",kind.equals("targetGround")?"required":"none","target","unsupported")));
        }
        return map("worldEpoch",epoch,"frame",engine.bx,"actorId",Long.toString(actor.eh),"actions",rows);
    }
}

import android.content.ServerContext;
import com.corrodinggames.rts.game.i;
import com.corrodinggames.rts.game.n;
import com.corrodinggames.rts.game.units.*;
import com.corrodinggames.rts.gameFramework.l;
import com.corrodinggames.rts.gameFramework.s;
import java.util.*;

/** Fixed input to the original PC frame entry; never schedules individual world objects. */
public final class NativeFullEngineSession {
    public final i engine;
    public long outerCalls;
    static final class NoInputView extends com.corrodinggames.rts.java.d {
        final com.corrodinggames.rts.appFramework.m input=new com.corrodinggames.rts.appFramework.m();
        NoInputView(){a=1280;b=720;}
        @Override public com.corrodinggames.rts.appFramework.m k(){return input;}
    }
    public NativeFullEngineSession(String map) throws Exception {this(map,null);}
    public NativeFullEngineSession(String map,java.util.function.Consumer<i> setup) throws Exception {
        this(map,setup,true);
    }
    public NativeFullEngineSession(String map,java.util.function.Consumer<i> setup,boolean loadOffline) throws Exception {
        android.os.Looper.a();l.aU=true;l.bb=true;l.aB=true;l.aJ=true;l.ck=new android.graphics.Point(1280,720);
        Class.forName("com.corrodinggames.rts.gameFramework.a.e").getField("c").set(null,Class.forName("com.corrodinggames.rts.gameFramework.a.f").getConstructor().newInstance());
        Class.forName("com.corrodinggames.rts.gameFramework.am").getField("a").set(null,Class.forName("com.corrodinggames.rts.gameFramework.av").getConstructor().newInstance());
        engine=(i)l.a(new ServerContext(),null);l.aW=true;engine.ap=new NoInputView();
        engine.bQ.enableSounds=false;engine.bQ.musicVolume=0;
        if(!loadOffline){if(setup!=null)setup.accept(engine);return;}
        engine.bs=new com.corrodinggames.rts.game.e(0);engine.bs.r=0;
        n opponent=new com.corrodinggames.rts.game.e(1);opponent.r=1;
        engine.dl=map;engine.dm=null;
        if(setup!=null)setup.accept(engine);
        engine.a(false,false,s.b);
        engine.bJ=20261021;engine.bX.ay.q=20261021;
    }
    public void step(){engine.a(1f,16);outerCalls++;long pace=Long.getLong("b04.paceNanos",0L);if(pace>0)java.util.concurrent.locks.LockSupport.parkNanos(pace);}
    public void advance(int calls){for(int j=0;j<calls;j++)step();}
    public java.io.File startRecording(String name)throws Exception {
        if(!name.matches("B04-[A-Za-z0-9_-]+\\.replay"))throw new IllegalArgumentException("invalid isolated replay name");
        java.lang.reflect.Method resolver=engine.cb.getClass().getDeclaredMethod("a",String.class,boolean.class);resolver.setAccessible(true);
        java.io.File target=(java.io.File)resolver.invoke(engine.cb,name,true);
        java.nio.file.Path base=java.nio.file.Paths.get("").toAbsolutePath().normalize(),path=target.toPath().toAbsolutePath().normalize();
        if(!path.startsWith(base)||java.nio.file.Files.exists(path))throw new IllegalStateException("replay path must be new and inside sandbox: "+path);
        engine.cb.d(name);if(!engine.cb.i()||!engine.cb.k()||engine.cb.j()||!target.isFile())throw new IllegalStateException("native replay recording failed");return target;
    }
}

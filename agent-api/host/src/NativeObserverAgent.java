import java.lang.instrument.*;
import java.security.ProtectionDomain;
import java.security.MessageDigest;
import java.nio.file.*;
import java.util.*;
import java.io.InputStream;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.commons.AdviceAdapter;

/** Insert diagnostic calls only; original instructions and return values are retained. */
public final class NativeObserverAgent {
    static final String Y="com/corrodinggames/rts/game/units/y", E="com/corrodinggames/rts/gameFramework/e";
    static final String AU="Lcom/corrodinggames/rts/game/units/au;", AD="Lcom/corrodinggames/rts/game/units/ad;";
    static final Map<String,String> EXPECTED=Map.of("com/corrodinggames/rts/game/i","38e14172a23de1124160045c5c984c0b3b0b453a1f25ff99ade03cab9fe86256",Y,"9b3373fb68746351759d503f36b96518d6570975d7ef543f3dbbf951cea76ca6",
        E,"35928e27695c6ea659d7112fcf8f446be11bbe51ac76247e10b1756446fd1587","com/corrodinggames/rts/game/units/am","084b4346868512a3eb5dcb67969403c40004a30bc6ee213b64750e10b138fa58","com/corrodinggames/rts/game/units/custom/j","7ff72ba4225427de47df49f3a2fef2ab2d99b22024d662eea687ce41d662aefc","com/corrodinggames/rts/game/units/d/k","af8073d1b7ca38b54ab7f7acbf05e27c62e6e74a210601187da32a614f115011");
    static String tag(String owner,String name,String desc) {
        if(owner.equals("com/corrodinggames/rts/game/i")){if(name.equals("a")&&desc.equals("(F)V"))return "engine_core";if(name.equals("a")&&desc.equals("(FI)V"))return "engine_frame";return null;}
        String action="Lcom/corrodinggames/rts/game/units/a/s;", item="Lcom/corrodinggames/rts/game/units/d/j;", unit="Lcom/corrodinggames/rts/game/units/am;", point="Landroid/graphics/PointF;";
        if(owner.endsWith("/am")||owner.endsWith("/custom/j"))return name.equals("a")&&desc.equals("("+action+"Z"+point+unit+")V")?"action_handler":null;
        if(owner.endsWith("/d/k")){
            if(name.equals("a")&&desc.equals("("+action+"Z"+point+unit+")"+item))return "production_operation";
            if(name.equals("a")&&desc.equals("("+item+"FZF)"+unit))return "production_spawn";
            return null;
        }
        if(owner.equals(E)) {
            if(name.equals("k")&&desc.equals("()V"))return "dispatch";
            if(name.equals("i")&&desc.equals("()V"))return "packet_resolve";
            return null;
        }
        if(name.equals("a")&&desc.equals("("+AU+"Z)Z"))return "validate";
        if(name.equals("d")&&desc.equals("("+AU+")"+AU))return "copy_append";
        if(name.equals("a")&&desc.equals("(F"+AU+AD+"Z)V"))return "executor_move";
        if(name.equals("i")&&desc.equals("(F"+AU+AD+")V"))return "executor_repair";
        if(name.equals("g")&&desc.equals("(F"+AU+AD+")V"))return "executor_attack";
        if(desc.equals("()"+AU))return name.equals("ap")?"append_slot":name.equals("ao")?"prepend_slot":null;
        if(desc.equals("()V"))return Map.of("az","clear","ay","advance","ax","advance_context","au","remove_tail","aA","preserve_work").get(name);
        if(name.equals("n")&&desc.equals("(I)V"))return "remove_index";
        return null;
    }
    static String sha(byte[] raw) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));}
    // 读层级，避免递归装载。
    static final class Hierarchy {
        final ClassLoader loader;final Map<String,ClassReader> classes=new HashMap<>();
        Hierarchy(ClassLoader loader){this.loader=loader;}
        ClassReader read(String name){return classes.computeIfAbsent(name,key->{
            try(InputStream stream=loader.getResourceAsStream(key+".class")){if(stream==null)throw new IllegalStateException("missing hierarchy "+key);return new ClassReader(stream);}
            catch(Exception ex){throw new IllegalStateException(ex);}
        });}
        boolean assignable(String parent,String child){
            if(parent.equals(child)||parent.equals("java/lang/Object"))return true;
            ClassReader info=read(child);for(String implemented:info.getInterfaces())if(assignable(parent,implemented))return true;
            return info.getSuperName()!=null&&assignable(parent,info.getSuperName());
        }
        String common(String a,String b){
            if(a.equals(b))return a;
            if(a.startsWith("[")&&b.startsWith("[")){
                String x=a.substring(1),y=b.substring(1);
                if(x.length()==1||y.length()==1)return "java/lang/Object";
                String c=common(x.startsWith("L")?x.substring(1,x.length()-1):x,y.startsWith("L")?y.substring(1,y.length()-1):y);
                return "["+(c.startsWith("[")?c:"L"+c+";");
            }
            if(a.startsWith("[")||b.startsWith("[")){
                String other=a.startsWith("[")?b:a;
                return Set.of("java/lang/Cloneable","java/io/Serializable").contains(other)?other:"java/lang/Object";
            }
            if(assignable(a,b))return a;if(assignable(b,a))return b;
            if((read(a).getAccess()&Opcodes.ACC_INTERFACE)!=0||(read(b).getAccess()&Opcodes.ACC_INTERFACE)!=0)return "java/lang/Object";
            String parent=read(a).getSuperName();while(parent!=null&&!assignable(parent,b))parent=read(parent).getSuperName();
            return parent==null?"java/lang/Object":parent;
        }
    }
    public static void premain(String args,Instrumentation instrumentation) {
        System.setProperty("b02.agent.present","true");
        instrumentation.addTransformer(new ClassFileTransformer() {
            public byte[] transform(ClassLoader loader,String name,Class<?> redef,ProtectionDomain domain,byte[] original) {
                if(!EXPECTED.containsKey(name))return null;
                try {
                    if(!EXPECTED.get(name).equals(sha(original)))throw new IllegalStateException("unexpected original class "+name);
                    List<String> methods=new ArrayList<>(),sites=new ArrayList<>();
                    ClassReader reader=new ClassReader(original);Hierarchy hierarchy=new Hierarchy(loader);
                    ClassWriter writer=new ClassWriter(reader,ClassWriter.COMPUTE_MAXS|ClassWriter.COMPUTE_FRAMES){
                        protected String getCommonSuperClass(String a,String b){return hierarchy.common(a,b);}
                    };
                    reader.accept(new ClassVisitor(Opcodes.ASM8,writer) {
                        public MethodVisitor visitMethod(int access,String method,String descriptor,String signature,String[] exceptions) {
                            MethodVisitor delegate=super.visitMethod(access,method,descriptor,signature,exceptions);
                            String kind=tag(name,method,descriptor); if(kind==null)return delegate;
                            methods.add(kind+":"+method+descriptor);
                            return new AdviceAdapter(Opcodes.ASM8,delegate,access,method,descriptor) {
                                final Map<String,Integer> callOrdinals=new HashMap<>();
                                protected void onMethodEnter() {
                                    if(kind.startsWith("engine_")){visitLdcInsn(kind);loadArg(0);super.visitMethodInsn(INVOKESTATIC,"NativeEngineTrace","entry","(Ljava/lang/String;F)V",false);}
                                    loadThis();visitLdcInsn(kind);
                                    if(kind.equals("action_handler")||kind.equals("production_operation")){loadArgArray();}
                                    else if(kind.equals("production_spawn"))loadArg(0);
                                    else if(kind.equals("validate")||kind.equals("copy_append"))loadArg(0);
                                    else if(kind.startsWith("executor_"))loadArg(1);
                                    else if(kind.equals("remove_index")){loadArg(0);box(Type.INT_TYPE);}
                                    else visitInsn(ACONST_NULL);
                                    super.visitMethodInsn(INVOKESTATIC,"NativeCommandLifecycleHooks","enter","(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)V",false);
                                }
                                protected void onMethodExit(int opcode) {
                                    if(opcode==ATHROW)return;
                                    Type result=Type.getReturnType(descriptor);int local=-1;
                                    if(opcode==ARETURN||opcode==IRETURN){dup();local=newLocal(result);storeLocal(local);}
                                    loadThis();visitLdcInsn(kind);
                                    if(local<0)visitInsn(ACONST_NULL);else{loadLocal(local);if(opcode==IRETURN)box(result);}
                                    super.visitMethodInsn(INVOKESTATIC,"NativeCommandLifecycleHooks","exit","(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/Object;)V",false);
                                }
                                public void visitMethodInsn(int opcode,String owner,String called,String desc,boolean itf) {
                                    if(kind.equals("engine_core")){
                                        if(owner.equals("com/corrodinggames/rts/gameFramework/w")&&called.equals("a")&&desc.equals("(F)V")){
                                            dup2();super.visitMethodInsn(INVOKESTATIC,"NativeEngineTrace","object","(Ljava/lang/Object;F)V",false);
                                        }
                                        String stage=null;
                                        if(owner.equals("com/corrodinggames/rts/gameFramework/c")&&called.equals("c"))stage="controller_stage";
                                        if(owner.equals("com/corrodinggames/rts/game/n")&&called.equals("f"))stage="team_economy_stage";
                                        if(owner.equals("com/corrodinggames/rts/gameFramework/k/l")&&called.equals("b"))stage="path_stage";
                                        if(owner.equals("com/corrodinggames/rts/game/units/custom/j")&&called.equals("a")&&desc.equals("(FI)V"))stage="custom_event_stage";
                                        if(stage!=null){visitLdcInsn(stage);super.visitMethodInsn(INVOKESTATIC,"NativeEngineTrace","hit","(Ljava/lang/String;)V",false);}
                                    }
                                    if(owner.equals(Y)&&desc.equals("()V")&&Set.of("az","ay","ax","au","aA").contains(called)) {
                                        int ordinal=callOrdinals.merge(called,1,Integer::sum);
                                        String site=kind+"/"+called+"/"+ordinal;sites.add(site);
                                        dup();visitLdcInsn(site);
                                        super.visitMethodInsn(INVOKESTATIC,"NativeCommandLifecycleHooks","site","(Ljava/lang/Object;Ljava/lang/String;)V",false);
                                    }
                                    super.visitMethodInsn(opcode,owner,called,desc,itf);
                                }
                            };
                        }
                    },ClassReader.EXPAND_FRAMES);
                    byte[] transformed=writer.toByteArray();
                    String report="{\"class\":\""+name+"\",\"originalSHA256\":\""+sha(original)+"\",\"transformedSHA256\":\""+sha(transformed)+"\",\"methods\":\""+methods+"\",\"sites\":\""+sites+"\"}\n";
                    Files.writeString(Paths.get(System.getProperty("b02.agent.audit")),report,StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    System.setProperty("b02.agent.transformed."+name,"true");return transformed;
                } catch(Throwable failure) {
                    System.setProperty("b02.agent.failure",failure.toString());failure.printStackTrace();return null;
                }
            }
        });
    }
}

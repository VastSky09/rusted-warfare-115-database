/** No native types in callback signatures; startup hooks are inert until explicitly attached. */
public final class NativeCommandLifecycleHooks {
    static NativeCommandLifecycleObserver active;
    static long failures;
    public static void enter(Object receiver,String method,Object argument) {
        try{if(active!=null)active.enter(receiver,method,argument);}catch(Throwable ex){fault(ex);}
    }
    public static void exit(Object receiver,String method,Object result) {
        try{if(active!=null)active.exit(receiver,method,result);}catch(Throwable ex){fault(ex);}
    }
    public static void site(Object receiver,String site) {
        try{if(active!=null)active.site(receiver,site);}catch(Throwable ex){fault(ex);}
    }
    static void fault(Throwable ex) {
        failures++;
        try{if(active!=null)active.coverageFault(ex.toString());}catch(Throwable ignored){}
    }
}

import java.net.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Bounded HTTP/1.1 close-after-response transport; no original game classes. */
public final class NativeAgentHttpService implements AutoCloseable {
    final ServerSocket server;final NativeAgentDispatcher dispatcher;final byte[][] tokens;final Thread acceptor;volatile boolean closed;
    final ScheduledThreadPoolExecutor deadlines=new ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"B05-http-deadline");t.setDaemon(true);return t;});
    final ConcurrentHashMap<Socket,ScheduledFuture<?>> sockets=new ConcurrentHashMap<>();
    final ThreadPoolExecutor workers=new ThreadPoolExecutor(4,4,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(32),r->{Thread t=new Thread(r,"B05-http");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
    final AtomicLong received=new AtomicLong(),unauthorized=new AtomicLong(),waitTimeouts=new AtomicLong(),responseNanos=new AtomicLong(),transportOverloads=new AtomicLong();
    record Request(String method,String path,Map<String,String> headers,InputStream input){}
    NativeAgentHttpService(NativeAgentDispatcher dispatcher,int port,String token0,String token1)throws Exception {
        this.dispatcher=dispatcher;if(token0==null||token1==null||token0.length()<32||token1.length()<32||token0.equals(token1))throw new IllegalArgumentException("trusted local credentials required");deadlines.setRemoveOnCancelPolicy(true);
        tokens=new byte[][]{("Bearer "+token0).getBytes(StandardCharsets.UTF_8),("Bearer "+token1).getBytes(StandardCharsets.UTF_8)};
        server=new ServerSocket();server.bind(new InetSocketAddress("127.0.0.1",port),32);
        acceptor=new Thread(this::accept,"B05-http-accept");acceptor.setDaemon(true);acceptor.start();
    }
    int port(){return server.getLocalPort();}
    void accept(){while(!closed)try{
        Socket socket=server.accept();socket.setSoTimeout(3000);socket.setTcpNoDelay(true);
        sockets.put(socket,deadlines.schedule(()->cleanup(socket),3,TimeUnit.SECONDS));
        try{workers.execute(()->handle(socket));}catch(RejectedExecutionException ex){transportOverloads.incrementAndGet();try{respond(socket,NativeAgentDispatcher.error(503,"transport_busy"));}finally{cleanup(socket);}}
    }catch(IOException ex){if(!closed)transportOverloads.incrementAndGet();}}
    static Request parse(Socket socket)throws IOException {
        InputStream input=new BufferedInputStream(socket.getInputStream());ByteArrayOutputStream header=new ByteArrayOutputStream();int tail=0;
        while(header.size()<8192){int value=input.read();if(value<0)throw new NativeAgentProtocol.Fault(400,"invalid_http");header.write(value);tail=(tail<<8)|value;if(tail==0x0d0a0d0a)break;}
        if(tail!=0x0d0a0d0a)throw new NativeAgentProtocol.Fault(431,"headers_too_large");
        String text=header.toString(StandardCharsets.ISO_8859_1);String[] lines=text.split("\r\n"),first=lines[0].split(" ",-1);
        if(first.length!=3||!first[2].equals("HTTP/1.1")||!first[1].startsWith("/"))throw new NativeAgentProtocol.Fault(400,"invalid_http");
        Map<String,String> fields=new HashMap<>();for(int i=1;i<lines.length;i++){
            int colon=lines[i].indexOf(':');if(colon<1||i>64)throw new NativeAgentProtocol.Fault(400,"invalid_http");
            String name=lines[i].substring(0,colon).toLowerCase(Locale.ROOT);if(!name.matches("[a-z0-9-]+")||fields.putIfAbsent(name,lines[i].substring(colon+1).trim())!=null)throw new NativeAgentProtocol.Fault(400,"invalid_http");
        }
        if(!fields.containsKey("host")||fields.containsKey("transfer-encoding")||fields.containsKey("content-encoding"))throw new NativeAgentProtocol.Fault(400,"unsupported_http_framing");
        return new Request(first[0],first[1],fields,input);
    }
    int authenticate(Request request){String auth=request.headers.get("authorization");if(auth==null)return -1;byte[] value=auth.getBytes(StandardCharsets.UTF_8);for(int i=0;i<tokens.length;i++)if(MessageDigest.isEqual(value,tokens[i]))return i;return -1;}
    static String body(Request request)throws Exception {
        if(!request.headers.getOrDefault("content-type","").split(";")[0].trim().equalsIgnoreCase("application/json"))throw new NativeAgentProtocol.Fault(415,"json_required");
        String length=request.headers.getOrDefault("content-length","");if(!length.matches("0|[1-9][0-9]{0,7}"))throw new NativeAgentProtocol.Fault(400,"invalid_http");int size=Integer.parseInt(length);if(size>65536)throw new NativeAgentProtocol.Fault(413,"body_too_large");
        byte[] bytes=request.input.readNBytes(size);if(bytes.length!=size)throw new NativeAgentProtocol.Fault(400,"invalid_http");
        try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException e){throw new NativeAgentProtocol.Fault(400,"invalid_json");}
    }
    NativeAgentDispatcher.Reply route(Request request,int player,long start)throws Exception {
        String version=request.headers.getOrDefault("x-agent-api-version","0.1.0");
        if(!Set.of("0.1.0","0.2.0").contains(version))throw new NativeAgentProtocol.Fault(400,"unsupported_api_version");
        String method=request.method,path=request.path;if(path.contains("?"))throw new NativeAgentProtocol.Fault(400,"invalid_parameters");Object result;
        if(method.equals("GET")){
            if(path.equals("/v1/schema"))return new NativeAgentDispatcher.Reply(200,NativeAgentApi.schema(version));
            if(path.equals("/v1/map"))result=dispatcher.read(player,"map",null,start);
            else if(path.equals("/v1/world"))result=dispatcher.read(player,"world",null,start);
            else if(path.equals("/v1/observe"))result=dispatcher.read(player,"observe",null,start);
            else if(path.matches("/v1/units/[1-9][0-9]{0,18}/actions"))result=dispatcher.read(player,"actions",NativeAgentProtocol.id(path.split("/")[3]),start);
            else if(path.matches("/v1/requests/[A-Za-z0-9._-]{1,96}"))result=dispatcher.read(player,"request",path.substring("/v1/requests/".length()),start);
            else throw new NativeAgentProtocol.Fault(404,"not_found");
        }else if(method.equals("POST")&&(path.equals("/v1/commands")||path.equals("/v1/actions"))){
            String operation=path.endsWith("actions")?"action":"command";Object parsed;
            try{parsed=NativeAgentJson.parse(body(request));}catch(IllegalArgumentException e){throw new NativeAgentProtocol.Fault(400,"invalid_json");}
            if(version.equals("0.1.0")&&parsed instanceof Map){Object kind=((Map<?,?>)parsed).get("kind");if("attack".equals(kind)||"attack_move".equals(kind))throw new NativeAgentProtocol.Fault(400,"unsupported_api_version");}
            result=dispatcher.admit(player,operation,NativeAgentProtocol.normalize(operation,parsed),start);
        }else throw new NativeAgentProtocol.Fault(404,"not_found");
        if(result instanceof NativeAgentDispatcher.Reply)return (NativeAgentDispatcher.Reply)result;
        try{return ((CompletableFuture<NativeAgentDispatcher.Reply>)result).get(200,TimeUnit.MILLISECONDS);}
        catch(TimeoutException e){waitTimeouts.incrementAndGet();return new NativeAgentDispatcher.Reply(202,NativeAgentJson.stringify(NativeAgentProtocol.map("stage","QUEUED_FOR_ENGINE","result","unknown","meaning","transport_wait_expired_execution_not_cancelled")));}
    }
    static NativeAgentDispatcher.Reply representation(NativeAgentDispatcher.Reply response,String version){
        if(!version.equals("0.1.0"))return response;
        Map<String,Object> dto=NativeAgentProtocol.object(NativeAgentJson.parse(response.json()));
        if(!dto.containsKey("apiVersion"))return response;
        dto.put("apiVersion","0.1.0");
        if(dto.get("features")instanceof List){List<Object> legacy=new ArrayList<>((List<?>)dto.get("features"));legacy.removeAll(List.of("ordinary_attack","ordinary_attack_move"));dto.put("features",legacy);}
        return new NativeAgentDispatcher.Reply(response.status(),NativeAgentJson.stringify(dto));
    }
    static void respond(Socket socket,NativeAgentDispatcher.Reply response)throws IOException {
        byte[] body=response.json().getBytes(StandardCharsets.UTF_8);String header="HTTP/1.1 "+response.status()+" Response\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: "+body.length+"\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n\r\n";
        OutputStream out=socket.getOutputStream();out.write(header.getBytes(StandardCharsets.US_ASCII));out.write(body);out.flush();
    }
    void handle(Socket socket){long start=System.nanoTime();received.incrementAndGet();NativeAgentDispatcher.Reply response;String version="0.1.0";
        try{Request request=parse(socket);int player=authenticate(request);
            version=request.headers.getOrDefault("x-agent-api-version","0.1.0");
            if(player<0||!dispatcher.authorizedPlayer(player)){unauthorized.incrementAndGet();response=NativeAgentDispatcher.error(401,"unauthorized");}
            else if(request.headers.containsKey("origin"))response=NativeAgentDispatcher.error(403,"origin_not_allowed");
            else response=route(request,player,start);
        }catch(NativeAgentProtocol.Fault f){response=NativeAgentDispatcher.error(f.status,f.code);}catch(Exception ex){response=NativeAgentDispatcher.error(500,"internal_error");}
        try{respond(socket,representation(response,version));}catch(IOException ignored){}finally{cleanup(socket);responseNanos.addAndGet(System.nanoTime()-start);}
    }
    Map<String,Object> stats(){return NativeAgentProtocol.map("httpRequests",received.get(),"unauthorized",unauthorized.get(),"transportWaitTimeouts",waitTimeouts.get(),"responseNanos",responseNanos.get(),"transportOverloads",transportOverloads.get(),"bind","127.0.0.1","workers",4,"workerQueueCapacity",32,"socketReadTimeoutMs",3000,"protocol","HTTP/1.1 content-length only; connection close; no TLS/chunked/CORS");}
    void cleanup(Socket socket){ScheduledFuture<?> deadline=sockets.remove(socket);if(deadline!=null)deadline.cancel(false);try{socket.close();}catch(IOException ignored){}}
    public void close(){closed=true;try{server.close();}catch(IOException ignored){}workers.shutdownNow();for(Socket socket:sockets.keySet())cleanup(socket);deadlines.shutdownNow();}
}

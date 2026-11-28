import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Safe terminal receipts only. Caller must prove termination before releasing live payloads. */
public final class NativeAgentRequestStore implements AutoCloseable {
    public enum TerminalBasis {
        OBSERVER_ARCHIVED,
        REJECTED_BEFORE_NATIVE_SUBMISSION,
        CLOSED_BEFORE_NATIVE_SUBMISSION
    }
    public record Stored(String worldEpoch,int player,String requestId,String fingerprint,
                         String safeJson,TerminalBasis terminalBasis,String recordSha256) {}
    public static final class ConflictException extends IOException {
        public ConflictException(){super("request_id_conflict");}
    }
    static final String FORMAT="native-agent-request-store/1";
    static final int MAX_RECORD_BYTES=4*1024*1024,MAX_HEADER_BYTES=8192;
    static final Set<String> HEADER_KEYS=Set.of("format","worldEpoch","playerId","requestId","fingerprint","terminalBasis","safeBytes","safeSha256","recordSha256");
    final Path directory;
    final String epoch;
    final FileChannel ownerFile;
    final FileLock ownerLock;
    long saved,existingSaves,loads,hits,misses,conflicts,failures,bytesWritten;
    boolean closed;

    public NativeAgentRequestStore(Path directory,String worldEpoch) throws IOException {
        if(worldEpoch==null||worldEpoch.isBlank()||worldEpoch.length()>160)throw new IllegalArgumentException("invalid_world_epoch");
        NativeAgentJson.stringify(worldEpoch);
        this.directory=directory.toAbsolutePath().normalize();epoch=worldEpoch;Files.createDirectories(this.directory);
        ownerFile=FileChannel.open(this.directory.resolve("owner.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
        FileLock acquired=null;
        try{acquired=ownerFile.tryLock();if(acquired==null)throw new IOException("request_store_already_owned");}
        catch(IOException|OverlappingFileLockException failure){ownerFile.close();throw new IOException("request_store_already_owned",failure);}
        ownerLock=acquired;
    }
    static Map<String,Object> map(Object... pairs){Map<String,Object> result=new LinkedHashMap<>();for(int i=0;i<pairs.length;i+=2)result.put((String)pairs[i],pairs[i+1]);return result;}
    static String sha(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception failure){throw new IllegalStateException(failure);}}
    static byte[] utf8(String text){return text.getBytes(StandardCharsets.UTF_8);}
    public static String fingerprint(String operation,Map<String,Object> normalizedBody) {
        if(operation==null||operation.isBlank()||normalizedBody==null)throw new IllegalArgumentException("invalid_request_fingerprint");
        return sha(utf8(operation+":"+NativeAgentJson.canonical(normalizedBody)));
    }
    void identity(int player,String requestId) {
        if(player<0||requestId==null||!requestId.matches("[A-Za-z0-9._-]{1,96}"))throw new IllegalArgumentException("invalid_request_identity");
    }
    Path path(int player,String requestId) {
        identity(player,requestId);
        String key=sha(utf8(NativeAgentJson.canonical(map("worldEpoch",epoch,"playerId",Integer.toString(player),"requestId",requestId))));
        return directory.resolve("request-"+key+".jsonl");
    }
    static Map<String,Object> object(Object value) throws IOException {
        if(!(value instanceof Map<?,?>))throw new IOException("request_store_corrupt");
        return (Map<String,Object>)value;
    }
    String safe(int player,String requestId,String safeJson) throws IOException {
        try {
            Map<String,Object> dto=object(NativeAgentJson.parse(safeJson));
            if(!epoch.equals(dto.get("worldEpoch"))||!Integer.toString(player).equals(dto.get("playerId"))||!requestId.equals(dto.get("requestId")))
                throw new IOException("safe_receipt_scope_mismatch");
            return NativeAgentJson.stringify(dto);
        }catch(IllegalArgumentException failure){throw new IOException("invalid_safe_receipt_json",failure);}
    }
    static String decode(byte[] bytes) throws IOException {
        try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException failure){throw new IOException("request_store_corrupt",failure);}
    }
    static String recordDigest(Map<String,Object> header,String safeJson) {
        Map<String,Object> copy=new LinkedHashMap<>(header);copy.remove("recordSha256");
        return sha(utf8(NativeAgentJson.canonical(copy)+"\n"+safeJson));
    }
    Stored read(Path file,int player,String requestId) throws IOException {
        byte[] bytes;
        try {
            if(Files.size(file)>MAX_RECORD_BYTES)throw new IOException("request_store_corrupt");
            bytes=Files.readAllBytes(file);
        }catch(NoSuchFileException absent){return null;}
        if(bytes.length>MAX_RECORD_BYTES)throw new IOException("request_store_corrupt");
        String text=decode(bytes);int newline=text.indexOf('\n');
        if(newline<0||newline>MAX_HEADER_BYTES||!text.endsWith("\n")||text.indexOf('\n',newline+1)!=text.length()-1)throw new IOException("request_store_corrupt");
        try {
            Map<String,Object> header=object(NativeAgentJson.parse(text.substring(0,newline)));
            if(!HEADER_KEYS.equals(header.keySet())||!FORMAT.equals(header.get("format"))||!epoch.equals(header.get("worldEpoch"))
                ||!Integer.toString(player).equals(header.get("playerId"))||!requestId.equals(header.get("requestId")))throw new IOException("request_store_corrupt");
            String fingerprint=(String)header.get("fingerprint"),digest=(String)header.get("recordSha256"),safeJson=text.substring(newline+1,text.length()-1);
            if(fingerprint==null||!fingerprint.matches("[0-9a-f]{64}")||digest==null||!digest.matches("[0-9a-f]{64}"))throw new IOException("request_store_corrupt");
            byte[] payload=utf8(safeJson);
            if(!Integer.toString(payload.length).equals(header.get("safeBytes"))||!sha(payload).equals(header.get("safeSha256"))||!recordDigest(header,safeJson).equals(digest))throw new IOException("request_store_corrupt");
            TerminalBasis basis=TerminalBasis.valueOf((String)header.get("terminalBasis"));
            if(!safe(player,requestId,safeJson).equals(safeJson))throw new IOException("request_store_corrupt");
            return new Stored(epoch,player,requestId,fingerprint,safeJson,basis,digest);
        }catch(RuntimeException failure){throw new IOException("request_store_corrupt",failure);}
    }
    /** Read is legal after close for the service's closed-world receipt window. */
    public synchronized Stored load(int player,String requestId) throws IOException {
        Path file=path(player,requestId);loads++;
        try{Stored result=read(file,player,requestId);if(result==null)misses++;else hits++;return result;}
        catch(IOException failure){failures++;throw failure;}
    }
    static void write(FileChannel file,byte[] bytes) throws IOException {ByteBuffer buffer=ByteBuffer.wrap(bytes);while(buffer.hasRemaining())file.write(buffer);}
    /** Returns only after force and atomic publication; caller may then evict the live Entry. */
    public synchronized Stored save(int player,String requestId,String fingerprint,String safeJson,TerminalBasis terminalBasis) throws IOException {
        if(closed)throw new IOException("request_store_closed");
        Path file=path(player,requestId);
        if(fingerprint==null||!fingerprint.matches("[0-9a-f]{64}")||terminalBasis==null)throw new IllegalArgumentException("invalid_terminal_receipt");
        try {
            Stored old=read(file,player,requestId);
            if(old!=null){if(!old.fingerprint.equals(fingerprint)){conflicts++;throw new ConflictException();}existingSaves++;return old;}
            String payload=safe(player,requestId,safeJson);byte[] safeBytes=utf8(payload);
            Map<String,Object> header=map("format",FORMAT,"worldEpoch",epoch,"playerId",Integer.toString(player),"requestId",requestId,"fingerprint",fingerprint,
                "terminalBasis",terminalBasis.name(),"safeBytes",Integer.toString(safeBytes.length),"safeSha256",sha(safeBytes));
            String digest=recordDigest(header,payload);header.put("recordSha256",digest);
            byte[] record=utf8(NativeAgentJson.stringify(header)+"\n"+payload+"\n");
            if(record.length>MAX_RECORD_BYTES)throw new IOException("safe_receipt_too_large");
            Path temporary=directory.resolve(file.getFileName()+".pending-"+UUID.randomUUID());
            try(FileChannel out=FileChannel.open(temporary,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){write(out,record);out.force(true);}
            // 发布成功才允许回收。
            Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE);
            saved++;bytesWritten+=record.length;return new Stored(epoch,player,requestId,fingerprint,payload,terminalBasis,digest);
        }catch(ConflictException conflict){throw conflict;}
        catch(IOException failure){failures++;throw failure;}
    }
    public synchronized Map<String,Object> stats() {
        return map("format",FORMAT,"recordsSavedThisInstance",saved,"existingSaves",existingSaves,"loads",loads,"hits",hits,"misses",misses,"conflicts",conflicts,
            "ioFailures",failures,"bytesWrittenThisInstance",bytesWritten,"residentReceiptIndexEntries",0,"closedForWrites",closed,
            "scope","caller-supplied authorized terminal snapshots; per epoch/player/id; single writer instance; no native termination validation, active-command restoration, automatic disk retention or crash replay guarantee");
    }
    @Override public synchronized void close() throws IOException {
        if(closed)return;closed=true;
        try{ownerLock.release();}finally{ownerFile.close();}
    }
}

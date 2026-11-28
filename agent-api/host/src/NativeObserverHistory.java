import com.corrodinggames.rts.game.units.am;
import com.corrodinggames.rts.gameFramework.e;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Engine-thread diagnostic history. Files are internal evidence, never an Agent projection. */
public final class NativeObserverHistory implements AutoCloseable {
    static final String ARCHIVED="history_archived";
    final NativeCommandLifecycleObserver observer;
    final Path directory,eventsPath;
    final FileChannel eventFile;
    long persistedSequence,persistedEvents,archivedRequests,releasedPacketReferences,releasedQueueReferences;
    boolean closed,poisoned;

    public NativeObserverHistory(NativeCommandLifecycleObserver observer,Path directory) throws IOException {
        this.observer=Objects.requireNonNull(observer);observer.thread();
        if(observer.sequence>0&&(observer.events.isEmpty()||((Number)observer.events.get(0).get("sequence")).longValue()!=1))
            throw new IllegalStateException("history must attach before any earlier observed events are evicted");
        this.directory=directory.toAbsolutePath();Files.createDirectories(this.directory);
        eventsPath=this.directory.resolve("events.jsonl");
        eventFile=FileChannel.open(eventsPath,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,StandardOpenOption.READ);
    }
    void boundary() {
        observer.thread();
        if(closed||poisoned)throw new IllegalStateException("history is closed or needs IO recovery");
        if(observer.paused||!observer.frames.isEmpty()||observer.extensions.stream().anyMatch(extension->!extension.balanced()))
            throw new IllegalStateException("history checkpoint requires a complete native-call boundary");
    }
    static void write(FileChannel channel,byte[] bytes) throws IOException {
        ByteBuffer buffer=ByteBuffer.wrap(bytes);while(buffer.hasRemaining())channel.write(buffer);
    }
    /** Force the entire resident segment before releasing any event maps. */
    public int flushEvents() throws IOException {
        boundary();int count=observer.events.size();if(count==0)return 0;
        long start=eventFile.size(),last=persistedSequence;
        try {
            eventFile.position(start);
            for(int i=0;i<count;i++) {
                Map<String,Object> event=observer.events.get(i);long sequence=((Number)event.get("sequence")).longValue();
                if(sequence!=last+1)throw new IOException("observed event sequence has a gap or duplicate");
                write(eventFile,(NativeAgentJson.stringify(event)+"\n").getBytes(StandardCharsets.UTF_8));last=sequence;
            }
            eventFile.force(true);
        }catch(IOException|RuntimeException failure) {
            try{eventFile.truncate(start);eventFile.position(start);eventFile.force(true);}
            catch(Throwable rollback){poisoned=true;failure.addSuppressed(rollback);}
            throw failure;
        }
        // 落盘后才释放。
        observer.events.subList(0,count).clear();persistedSequence=last;persistedEvents+=count;return count;
    }
    String key(String requestId) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((observer.worldEpoch+"\u0000"+requestId).getBytes(StandardCharsets.UTF_8)));}
        catch(Exception failure){throw new IllegalStateException(failure);}
    }
    Path summaryPath(String requestId){return directory.resolve("request-"+key(requestId)+".json");}
    Path referencesPath(String requestId){return directory.resolve("request-"+key(requestId)+".sequences");}
    static Set<Long> references(NativeCommandLifecycleObserver.Record record) {
        Set<Long> result=new LinkedHashSet<>();
        for(NativeCommandLifecycleObserver.Subject subject:record.subjects.values())result.addAll(subject.ambiguityEvents);
        if(record.action!=null)for(Object item:(Collection<?>)record.action.getOrDefault("evidenceSequences",List.of()))result.add(((Number)item).longValue());
        return result;
    }
    Set<Long> references(String requestId) throws IOException {
        NativeCommandLifecycleObserver.Record record=observer.requests.get(requestId);
        if(record==null)throw new IllegalArgumentException("unknown requestId");
        if(!ARCHIVED.equals(record.stage))return references(record);
        Set<Long> result=new HashSet<>();for(String line:Files.readAllLines(referencesPath(requestId),StandardCharsets.UTF_8))if(!line.isEmpty())result.add(Long.parseLong(line));return result;
    }
    /** Returns exact JSON, so no additional parser or Android JSONObject stub is required. */
    public String queryJson(String requestId) throws IOException {
        observer.thread();NativeCommandLifecycleObserver.Record record=observer.requests.get(requestId);
        if(record==null)throw new IllegalArgumentException("unknown requestId");
        if(!ARCHIVED.equals(record.stage))return NativeAgentJson.stringify(observer.queryInternal(requestId));
        String summary=Files.readString(summaryPath(requestId),StandardCharsets.UTF_8).stripTrailing();
        if(observer.fault==null)return summary;
        return NativeAgentJson.stringify(NativeCommandChannel.map("requestId",requestId,"worldEpoch",observer.worldEpoch,"stage",ARCHIVED,
            "effectCompletion","unknown","observerFault",observer.fault,"audience","bridge_internal_diagnostic",
            "historicalSummaryJson",summary,"meaning","archive snapshot is historical; current observer fault prevents a current confirmed projection"));
    }
    static long sequence(String line) throws IOException {
        String prefix="{\"sequence\":";int end=line.indexOf(',',prefix.length());
        if(!line.startsWith(prefix)||end<0)throw new IOException("unexpected persisted event schema");
        try{return Long.parseLong(line.substring(prefix.length(),end));}catch(NumberFormatException failure){throw new IOException("bad persisted sequence",failure);}
    }
    static boolean requestMatches(String line,String id) throws IOException {
        String marker="\"requestId\":";int start=line.indexOf(marker),end=line.indexOf(",\"fact\":",start+marker.length());
        if(start<0||end<0)throw new IOException("unexpected persisted request field order");
        return line.substring(start+marker.length(),end).equals(NativeAgentJson.stringify(id));
    }
    /** Includes persisted and resident facts, plus explicitly related shared evidence. */
    public List<String> evidenceJsonFor(String requestId) throws IOException {
        observer.thread();Set<Long> related=references(requestId);List<String> selected=new ArrayList<>();
        try(BufferedReader reader=Files.newBufferedReader(eventsPath,StandardCharsets.UTF_8)) {
            for(String line;(line=reader.readLine())!=null;){long seq=sequence(line);if(seq>persistedSequence)continue;
                if(requestMatches(line,requestId)||related.contains(seq))selected.add(line);}
        }
        for(Map<String,Object> event:observer.events)if(requestId.equals(event.get("requestId"))||related.contains(((Number)event.get("sequence")).longValue()))selected.add(NativeAgentJson.stringify(event));
        return Collections.unmodifiableList(selected);
    }
    Set<Object> liveQueueItems() throws Exception {
        Set<Object> result=Collections.newSetFromMap(new IdentityHashMap<>());
        for(am unit:am.bE.a())if(unit!=null&&!unit.ej&&NativeActionChannel.FACTORY.isInstance(unit))
            for(Object item:(Iterable<?>)NativeActionChannel.FACTORY.getMethod("dx").invoke(unit))result.add(item);
        return result;
    }
    boolean hasNativeDependency(NativeCommandLifecycleObserver.Record record,Set<Object> queueItems) {
        for(Map.Entry<e,NativeCommandLifecycleObserver.Record> entry:observer.packetRequests.entrySet())
            if(entry.getValue()==record&&NativeCommandChannel.pending(observer.engine,entry.getKey()))return true;
        for(List<NativeCommandLifecycleObserver.Task> tasks:observer.lineage.values())for(NativeCommandLifecycleObserver.Task task:tasks)
            if(record.requestId.equals(task.requestId))return true;
        for(NativeCommandLifecycleObserver.Extension extension:observer.extensions)if(extension instanceof NativeActionChannel) {
            NativeActionChannel channel=(NativeActionChannel)extension;
            for(Map.Entry<Object,Set<String>> entry:channel.itemOrigins.entrySet())if(entry.getValue().contains(record.requestId)&&queueItems.contains(entry.getKey()))return true;
        }
        return false;
    }
    static boolean taskTerminal(NativeCommandLifecycleObserver.Task task) {
        return task.certainty.startsWith("confirmed_")&&Set.of("native_move_goal_reached","native_repair_goal_reached","replaced_by_request","replaced_by_unregistered_packet",
            "stopped_by_request","stopped_by_unregistered_packet","rejected_incompatible_repair_target").contains(task.termination);
    }
    boolean terminal(NativeCommandLifecycleObserver.Record record) {
        if(ARCHIVED.equals(record.stage)||observer.fault!=null)return false;
        if(record.stage.equals("adapter_rejected")||record.stage.equals("NO_RESOLVED_ORDERABLE_SUBJECT"))return true;
        if(!record.dispatched)return false;
        for(NativeCommandLifecycleObserver.Subject subject:record.subjects.values())if(!subject.ambiguities.isEmpty())return false;
        if(record.action!=null) {
            return "confirmed_native_product_creation".equals(record.action.get("effectCompletion"))
                ||"confirmed_native_remove_and_refund_path".equals(record.action.get("cancellation"))
                ||Set.of("cancelled_by_request","cancelled_by_unregistered_native_source").contains(String.valueOf(record.action.get("termination")))
                ||(!record.subjects.isEmpty()&&record.subjects.values().stream().allMatch(subject->subject.filtered));
        }
        if(record.subjects.isEmpty())return false;
        for(NativeCommandLifecycleObserver.Subject subject:record.subjects.values()) {
            if(!subject.resolution.equals("resolved")||subject.filtered)continue;
            if(!subject.tasks.isEmpty()){if(subject.tasks.stream().allMatch(NativeObserverHistory::taskTerminal))continue;return false;}
            if(Set.of("rejected_native_waypoint_validation","no_visible_add_capacity_29","native_stop_clear_observed").contains(subject.admission))continue;
            return false;
        }
        return true;
    }
    void durableFile(Path path,String text) throws IOException {
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);
        if(Files.exists(path)){if(!Arrays.equals(Files.readAllBytes(path),bytes))throw new IOException("conflicting existing history summary");return;}
        Path temporary=directory.resolve(path.getFileName()+".pending-"+UUID.randomUUID());
        try(FileChannel file=FileChannel.open(temporary,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){write(file,bytes);file.force(true);}
        Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE);
    }
    void release(NativeCommandLifecycleObserver.Record record,Set<Object> queueItems) {
        Iterator<Map.Entry<e,NativeCommandLifecycleObserver.Record>> packets=observer.packetRequests.entrySet().iterator();
        while(packets.hasNext()){Map.Entry<e,NativeCommandLifecycleObserver.Record> entry=packets.next();if(entry.getValue()==record){observer.packetIds.remove(entry.getKey());packets.remove();releasedPacketReferences++;}}
        for(NativeCommandLifecycleObserver.Extension extension:observer.extensions)if(extension instanceof NativeActionChannel) {
            NativeActionChannel channel=(NativeActionChannel)extension;Iterator<Map.Entry<Object,Set<String>>> items=channel.itemOrigins.entrySet().iterator();
            while(items.hasNext()){Map.Entry<Object,Set<String>> entry=items.next();if(!queueItems.contains(entry.getKey())&&entry.getValue().remove(record.requestId)&&entry.getValue().isEmpty()){
                channel.itemTokens.remove(entry.getKey());items.remove();releasedQueueReferences++;}}
            if(record.action!=null&&"confirmed_native_remove_and_refund_path".equals(record.action.get("cancellation"))) {
                Object removedToken=record.action.get("cancelledItemToken");Iterator<Map.Entry<Object,String>> tokens=channel.itemTokens.entrySet().iterator();
                while(tokens.hasNext()){Map.Entry<Object,String> entry=tokens.next();if(Objects.equals(removedToken,entry.getValue())&&!queueItems.contains(entry.getKey())&&!channel.itemOrigins.containsKey(entry.getKey())){tokens.remove();releasedQueueReferences++;}}
            }
        }
        List<Long> inputs=record.inputSubjects==null?List.of():Collections.unmodifiableList(new ArrayList<>(record.inputSubjects));
        NativeCommandLifecycleObserver.Record tombstone=new NativeCommandLifecycleObserver.Record(record.requestId,inputs);
        tombstone.stage=ARCHIVED;tombstone.packetId=record.packetId;tombstone.dispatched=record.dispatched;tombstone.networkEvidence=record.networkEvidence;
        observer.requests.put(record.requestId,tombstone);archivedRequests++;
        for(long actor:record.subjects.keySet()) {
            boolean otherActive=observer.requests.values().stream().anyMatch(other->!ARCHIVED.equals(other.stage)&&other.subjects.containsKey(actor));
            if(!otherActive&&observer.lineage.getOrDefault(actor,List.of()).isEmpty()){observer.lineage.remove(actor);observer.lastSamples.remove(actor);observer.nextSites.remove(actor);}
        }
    }
    /** Unknown, ambiguous, still-pending and still-referenced requests always remain resident. */
    public Map<String,Object> checkpoint(int maxArchives) throws Exception {
        boundary();if(maxArchives<0)throw new IllegalArgumentException("negative archive count");int flushed=flushEvents();Set<Object> queueItems=liveQueueItems();List<String> retired=new ArrayList<>();
        for(NativeCommandLifecycleObserver.Record record:new ArrayList<>(observer.requests.values())) {
            if(retired.size()>=maxArchives)break;
            if(!terminal(record)||hasNativeDependency(record,queueItems))continue;
            String summary=NativeAgentJson.stringify(observer.queryInternal(record.requestId))+"\n";StringBuilder refs=new StringBuilder();for(long sequence:references(record))refs.append(sequence).append('\n');
            durableFile(referencesPath(record.requestId),refs.toString());durableFile(summaryPath(record.requestId),summary);
            release(record,queueItems);retired.add(record.requestId);
        }
        Map<String,Object> result=stats();result.put("flushedEvents",flushed);result.put("retiredRequestIds",retired);return result;
    }
    public Map<String,Object> stats() throws IOException {
        observer.thread();long active=0,tasks=0,origins=0,tokens=0;
        for(NativeCommandLifecycleObserver.Record record:observer.requests.values())if(!ARCHIVED.equals(record.stage)){active++;for(NativeCommandLifecycleObserver.Subject subject:record.subjects.values())tasks+=subject.tasks.size();}
        for(NativeCommandLifecycleObserver.Extension extension:observer.extensions)if(extension instanceof NativeActionChannel){NativeActionChannel channel=(NativeActionChannel)extension;origins+=channel.itemOrigins.size();tokens+=channel.itemTokens.size();}
        return NativeCommandChannel.map("audience","bridge_internal_diagnostic","persistedSequence",persistedSequence,"persistedEvents",persistedEvents,"persistedBytes",Files.size(eventsPath),
            "residentEvents",observer.events.size(),"activeRecords",active,"archivedTombstones",archivedRequests,"residentTaskRecords",tasks,"packetReferences",observer.packetRequests.size(),
            "packetIdReferences",observer.packetIds.size(),"queueOriginReferences",origins,"queueTokenReferences",tokens,"releasedPacketReferences",releasedPacketReferences,"releasedQueueReferences",releasedQueueReferences,
            "limits","single process; full evidence on disk; request-ID tombstones remain O(history); unknown records never forced closed; no restart recovery or disk retention policy");
    }
    @Override public void close() throws IOException {
        if(closed)return;boundary();flushEvents();eventFile.close();closed=true;
    }
}

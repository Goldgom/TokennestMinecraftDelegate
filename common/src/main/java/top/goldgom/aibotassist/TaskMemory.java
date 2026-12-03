package top.goldgom.aibotassist;

import com.google.gson.JsonObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Each store has one writer: the local agent worker or the shared server thread. */
public final class TaskMemory {
    private static final int PAGE = 4096;
    public static JsonObject handle(Path world, UUID owner, UUID run, JsonObject request) throws IOException {
        String action = string(request,"operation");
        if (!action.equals("read") && !action.equals("archive")) throw new IllegalArgumentException("未知记忆操作");
        Path dir = world;
        for (String part : new String[]{"aibotassist","memorys",owner.toString()}) {
            dir = dir.resolve(part);
            if (Files.isSymbolicLink(dir)) throw new IOException("Invalid memory directory");
        }
        var index = file(dir,"memory.md");
        var pending = file(dir,".pending");
        if (Files.exists(pending,NOFOLLOW_LINKS)) finishIndex(dir,index,pending);
        var result = new JsonObject();
        if (action.equals("read")) {
            String id = request.has("id") ? string(request,"id") : "";
            Path path = index;
            if (!id.isEmpty()) {
                if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("归档 ID 无效");
                path = file(dir,"task-"+id+".md");
                if (!Files.isRegularFile(path,NOFOLLOW_LINKS)) throw new IllegalArgumentException("找不到该归档");
            }
            int offset = request.has("offset") ? request.get("offset").getAsBigDecimal().intValueExact() : 0;
            if (offset < 0) throw new IllegalArgumentException("记忆页偏移无效");
            String content = "";
            if (Files.exists(path,NOFOLLOW_LINKS)) {
                try (var in = Files.newBufferedReader(path,StandardCharsets.UTF_8)) {
                    in.skip(offset);
                    char[] buffer = new char[PAGE+1];
                    int n=0, read;
                    while (n<buffer.length && (read=in.read(buffer,n,buffer.length-n))!=-1) n+=read;
                    int end=Math.min(n,PAGE);
                    if(n>PAGE && Character.isHighSurrogate(buffer[end-1])) end--;
                    if(n>end) result.addProperty("next_offset",Math.addExact(offset,end));
                    content = new String(buffer,0,end);
                }
            }
            result.addProperty("content",content);
            result.addProperty("file",path.getFileName().toString());
        } else {
            String title = bounded(request,"title",100).replaceAll("\\s+"," ");
            String summary = bounded(request,"summary",320).replaceAll("\\s+"," ");
            String details = bounded(request,"details",12000);
            Files.createDirectories(dir);
            String filename="task-"+run+".md";
            var detail=file(dir,filename);
            if (!Files.exists(detail,NOFOLLOW_LINKS)) {
                String line = "- ["+title.replace("[","(").replace("]",")")+"]("+filename+") — "+summary;
                atomicText(dir,pending,filename+"\n"+line+"\n");
                atomicText(dir,detail,"# "+title+"\n\n"+summary+"\n\n"+details+"\n");
                finishIndex(dir,index,pending);
            }
            result.addProperty("id",run.toString());
            result.addProperty("file",filename);
        }
        result.addProperty("status","completed");
        return result;
    }
    private static String string(JsonObject args,String key) {
        var value=args.get(key);
        if (value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("缺少文本字段 "+key);
        return value.getAsString();
    }
    private static String bounded(JsonObject args,String key,int limit) {
        String text=string(args,key).strip();
        if (text.isEmpty() || text.length()>limit || text.indexOf('\0')>=0) throw new IllegalArgumentException("记忆字段长度无效 "+key);
        return text;
    }
    private static Path file(Path dir,String name) throws IOException {
        Path path=dir.resolve(name);
        if (Files.isSymbolicLink(path)) throw new IOException("Invalid memory file");
        return path;
    }
    private static void atomicText(Path dir,Path target,String text) throws IOException {
        Path tmp=Files.createTempFile(dir,".memory-",".tmp");
        try {
            Files.writeString(tmp,text);
            replace(tmp,target);
        } finally { Files.deleteIfExists(tmp); }
    }
    private static void replace(Path tmp,Path target) throws IOException {
        try { Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(tmp,target,StandardCopyOption.REPLACE_EXISTING); }
    }
    private static void finishIndex(Path dir,Path index,Path pending) throws IOException {
        if (Files.size(pending)>4096) throw new IOException("Invalid pending memory");
        var lines=Files.readAllLines(pending);
        if (lines.size()!=2 || !lines.getFirst().matches("task-[a-f0-9-]{36}\\.md")) throw new IOException("Invalid pending memory");
        if (Files.isRegularFile(file(dir,lines.getFirst()),NOFOLLOW_LINKS)) {
            byte[] entry=(lines.get(1)+"\n").getBytes(StandardCharsets.UTF_8);
            Path tmp=Files.createTempFile(dir,".index-",".tmp");
            try {
                try (var out=Files.newOutputStream(tmp)) {
                    out.write(entry);
                    if (Files.exists(index,NOFOLLOW_LINKS)) {
                        try (var old=Files.newInputStream(index)) {
                            byte[] prefix=old.readNBytes(entry.length);
                            if (java.util.Arrays.equals(prefix,entry)) { Files.deleteIfExists(pending); return; }
                            out.write(prefix); old.transferTo(out);
                        }
                    }
                }
                replace(tmp,index);
            } finally { Files.deleteIfExists(tmp); }
        }
        Files.deleteIfExists(pending);
    }
    private TaskMemory() {}
}

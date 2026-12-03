package top.goldgom.aibotassist;

import com.google.gson.JsonObject;
import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TaskMemoryTest {
    @TempDir Path saves;
    @Test void recallsCompletedTasksOnlyFromTheSameSaveAndPlayer() throws Exception {
        var world=saves.resolve("world-a");var owner=UUID.randomUUID();var run=UUID.randomUUID();
        var write=new JsonObject();write.addProperty("operation","archive");write.addProperty("title","南站");
        write.addProperty("summary","铁路已联通");write.addProperty("details","复核轨道方向。".repeat(900));
        TaskMemory.handle(world,owner,run,write);TaskMemory.handle(world,owner,run,write);
        var dir=world.resolve("aibotassist/memorys").resolve(owner.toString());
        assertEquals(1,Files.readAllLines(dir.resolve("memory.md")).size());
        var read=new JsonObject();read.addProperty("operation","read");
        assertTrue(TaskMemory.handle(world,owner,run,read).get("content").getAsString().contains("铁路已联通"));
        assertEquals("",TaskMemory.handle(saves.resolve("world-b"),owner,run,read).get("content").getAsString());
        assertEquals("",TaskMemory.handle(world,UUID.randomUUID(),run,read).get("content").getAsString());
        read.addProperty("id",run.toString());var first=TaskMemory.handle(world,owner,run,read);read.add("offset",first.get("next_offset"));
        var rest=TaskMemory.handle(world,owner,run,read);
        assertEquals(Files.readString(dir.resolve("task-"+run+".md")),first.get("content").getAsString()+rest.get("content").getAsString());
        read.addProperty("id","../memory");assertThrows(IllegalArgumentException.class,()->TaskMemory.handle(world,owner,run,read));
    }
    @Test void repairsInterruptedIndexWithoutDuplicatingEntry() throws Exception {
        var owner=UUID.randomUUID();var run=UUID.randomUUID();
        var dir=Files.createDirectories(saves.resolve("aibotassist/memorys/"+owner));
        var file="task-"+run+".md";var entry="- [水泵]("+file+") — 已冷却";
        Files.writeString(dir.resolve(file),"已核实");Files.writeString(dir.resolve(".pending"),file+"\n"+entry+"\n");
        var read=new JsonObject();read.addProperty("operation","read");
        assertEquals(entry+"\n",TaskMemory.handle(saves,owner,run,read).get("content").getAsString());
        Files.writeString(dir.resolve(".pending"),file+"\n"+entry+"\n");
        assertEquals(entry+"\n",TaskMemory.handle(saves,owner,run,read).get("content").getAsString());
        assertFalse(Files.exists(dir.resolve(".pending")));
    }
}

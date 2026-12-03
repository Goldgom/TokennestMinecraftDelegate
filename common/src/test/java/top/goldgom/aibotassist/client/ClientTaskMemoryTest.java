package top.goldgom.aibotassist.client;

import com.google.gson.JsonObject;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ClientTaskMemoryTest {
    @TempDir Path world;

    @Test void independentLoginSendsOnlyPermissionMetadata() throws Exception {
        var owner=UUID.randomUUID();
        var run=UUID.randomUUID();
        var store=new ClientTaskMemory(world,owner,run,"private-policy");
        var args=new JsonObject();
        args.addProperty("title","Private railway");
        args.addProperty("summary","South station complete");
        args.addProperty("details","Tracks checked");
        ClientTaskMemory.Access check=(shared,packet)->{
            assertFalse(shared);
            assertEquals(Set.of("operation","run","revision"),packet.keySet());
            assertEquals(run.toString(),packet.get("run").getAsString());
            assertEquals("private-policy",packet.get("revision").getAsString());
            return new JsonObject();
        };
        assertThrows(ClientServerApi.Failure.class,()->store.execute("archive",args,(s,p)->{throw new ClientServerApi.Failure("chip");},()->true));
        var current=new java.util.concurrent.atomic.AtomicBoolean(true);
        assertThrows(InterruptedException.class,()->store.execute("archive",args,(s,p)->{
            current.set(false);return new JsonObject();
        },current::get));
        assertFalse(Files.exists(world.resolve("aibotassist")));
        store.execute("archive",args,check,()->true);
        var read=new JsonObject();read.addProperty("id",run.toString());read.addProperty("offset",0);
        assertTrue(store.execute("read",read,check,()->true).get("content").getAsString().contains("Tracks checked"));
        assertThrows(InterruptedException.class,()->store.execute("read",read,check,()->false));
    }

    @Test void ownerPrivacyNoticeOnlyAppearsForRemoteSharedLogin() {
        var independent=new ClientServerApi.Policy(true,"independent","m","v",false,true);
        var shared=new ClientServerApi.Policy(true,"shared","m","v",false,true);
        assertFalse(independent.showOwnerPrivacyNotice(true));
        assertFalse(independent.showOwnerPrivacyNotice(false));
        assertTrue(shared.showOwnerPrivacyNotice(true));
        assertFalse(shared.showOwnerPrivacyNotice(false));
    }

    @Test void sharedLoginUsesOnlySharedArchivesAndSeparateHistory() throws Exception {
        var owner=UUID.randomUUID();var run=UUID.randomUUID();
        var store=new ClientTaskMemory(null,owner,run,"shared-policy");
        var args=new JsonObject();args.addProperty("details","shared details");
        var reply=new JsonObject();reply.addProperty("file","shared entry");
        assertEquals(reply,store.execute("archive",args,(shared,packet)->{
            assertTrue(shared);assertEquals("shared details",packet.get("details").getAsString());return reply;
        },()->true));
        assertThrows(ClientServerApi.Failure.class,()->store.execute("read",new JsonObject(),null,()->true));
        var history=new ChatSessionStore(world.resolve("sessions"));
        String personal=ChatSessionStore.key("same-world",owner),sharedChat=ChatSessionStore.sharedKey("same-world",owner);
        history.save(personal,new ChatSessionStore.Transcript(1,List.of(),"private draft"));
        assertEquals("",history.load(sharedChat).draft());
        history.save(sharedChat,new ChatSessionStore.Transcript(1,List.of(),"shared draft"));
        assertEquals("private draft",history.load(personal).draft());
    }
}

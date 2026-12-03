package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import top.goldgom.aibotassist.ModelRatings;
import static org.junit.jupiter.api.Assertions.*;

class PlanningAgentsTest {
    @Test void providerAliasesKeepVersionsSizesAndSnapshotRanges() {
        var main = "openai/gpt-4.1-2025-04-14";
        var mini = "gpt-4.1-mini-2025-04-14";
        assertTrue(ModelRatings.permits(main,mini));
        assertFalse(ModelRatings.permits(mini,main));
        assertEquals(ModelRatings.lookup("Claude Haiku 4.5"),ModelRatings.lookup("anthropic/claude-haiku-4-5"));
        assertNull(ModelRatings.lookup("custom/gpt-4.1"));
        assertNull(ModelRatings.lookup("gpt-4.1-preview-experimental"));
        assertTrue(ModelRatings.lookup("gpt-4o").low()<ModelRatings.lookup("gpt-4o").high());
        assertTrue(ModelRatings.permits("private-alias","private-alias"));
        assertFalse(ModelRatings.permits("private-alias",mini));
        assertFalse(ModelRatings.permits(main,"private-alias"));
    }
    @Test void siblingsOverlapAndReturnInSubmissionOrder() throws Exception {
        var request=JsonParser.parseString("""
            {"tasks":[{"task":"layout","model":"gpt-4.1-mini"},{"task":"materials"},{"task":"review","model":"auto"}]}
            """).getAsJsonObject();
        var barrier=new CyclicBarrier(3);
        var result=PlanningAgents.execute("gpt-4.1",request,()->List.of("gpt-4.1-mini"),(model,task)->{
            barrier.await(5,TimeUnit.SECONDS);
            if(task.equals("materials"))throw new IllegalArgumentException("capacity");
            var a=new JsonObject();a.addProperty("content",task);return a;
        },()->false).getAsJsonArray("results");
        assertEquals("layout",result.get(0).getAsJsonObject().get("content").getAsString());
        assertEquals("rejected",result.get(1).getAsJsonObject().get("status").getAsString());
        assertEquals("review",result.get(2).getAsJsonObject().get("content").getAsString());
    }
    @Test void refusesEscalationOrUnavailableModelsBeforeDispatch() {
        var calls=new AtomicInteger();
        for(String id:List.of("gpt-4.1","unknown-provider","gpt-4.1-nano")){
            var args=new JsonObject();args.addProperty("task","design");args.addProperty("model",id);
            assertThrows(IllegalArgumentException.class,()->PlanningAgents.execute("gpt-4.1-mini",args,()->List.of("gpt-4.1","unknown-provider"),
                (m,t)->{calls.incrementAndGet();return new JsonObject();},()->false));
        }
        assertEquals(0,calls.get());
    }
}

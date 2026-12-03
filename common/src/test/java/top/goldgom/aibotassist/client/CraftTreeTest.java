package top.goldgom.aibotassist.client;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CraftTreeTest {
    CraftTree.Route r(String id, long yield, Map<String,Long> inputs) {
        return new CraftTree.Route(id,yield,inputs,Map.of(),"crafting");
    }
    @Test void sharesRoundedBatchSurplusAndConsumesIntermediateInventory() {
        var routes=Map.of("part",List.of(r("part",1,Map.of("a",1L,"b",1L))),
            "a",List.of(r("a",1,Map.of("plank",2L))),"b",List.of(r("b",1,Map.of("plank",3L))),
            "plank",List.of(r("wood",4,Map.of("log",1L))));
        var plan=CraftTree.calculate("part",2,Map.of("b",2L),i->routes.getOrDefault(i,List.of()),"");
        assertEquals(Map.of("log",3L),plan.materials());assertEquals(Map.of("log",1L),plan.missing());
    }
    @Test void honorsSelectionAndReusesReturnedMoulds(){
        var mould=new CraftTree.Route("press",2,Map.of("mould",1L,"clay",3L),Map.of("mould",1L),"press");
        var result=CraftTree.calculate("brick",5,Map.of("mould",1L),
            i->i.equals("brick")?List.of(r("other",1,Map.of("coal",1L)),mould):List.of(),"press");
        assertEquals(Map.of("clay",9L,"mould",1L),result.materials());
        assertEquals(Map.of("clay",9L),result.missing());
    }
    @Test void cycleProducesFiniteExplicitBoundary(){
        var p=CraftTree.calculate("a",2,Map.of(),i->List.of(r(i,1,Map.of(i.equals("a")?"b":"a",1L))),"");
        assertEquals("boundary",p.lines().getLast().detail());
        assertEquals(Map.of("b",2L),p.materials());
    }
    @Test void chatRejectsOutOfBoundsStoryboard() {
        String json="{\"type\":\"ponder\",\"steps\":[{\"text\":\"show\",\"blocks\":[{\"id\":\"minecraft:stone\",\"x\":2,\"y\":1,\"z\":0}]}]}";
        assertInstanceOf(GuideSpec.class,ChatCards.parse("```card\n"+json+"\n```").getFirst());
        assertInstanceOf(ChatCards.TextSegment.class,ChatCards.parse("```card\n"+json.replace("\"x\":2","\"x\":70")+"\n```").getFirst());
    }
}

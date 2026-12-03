package top.goldgom.aibotassist.client.compat;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerrainMapCardTest {
    private static JsonObject input(String json){return JsonParser.parseString(json).getAsJsonObject();}

    @Test void distantLabelsFitWithoutLosingCoordinatesOrIncludingAnUnrelatedPlayer() {
        var request=input("""
            {"annotations":[{"x":-2000,"z":-350,"label":"Gate"},{"x":-1200,"z":-350,"label":"Farm"}]}
            """);
        var area=MapCoverage.forRequest(request,22000,-2300);
        assertEquals(-1600,area.x());assertEquals(-350,area.z());assertEquals(5,area.step());
        assertEquals(-2000,area.annotations().getFirst().x());
        request.addProperty("step",1);assertThrows(IllegalArgumentException.class,()->MapCoverage.forRequest(request,0,0));
        assertThrows(IllegalArgumentException.class,()->MapCoverage.forRequest(input("{\"annotations\":[{\"x\":1.5,\"z\":0,\"label\":\"A\"}]}"),0,0));
    }
    @Test void zoomAndLegacyPinsUseTheSameBlockAsTheUnderlyingMap() {
        var legacy=input("{\"x\":-16,\"z\":-8,\"step\":4}");
        var mark=input("{\"x\":23,\"z\":25}");
        assertEquals(-20,TerrainMapCard.markCoordinate(legacy,mark,"x"));
        assertEquals(-4,TerrainMapCard.markCoordinate(legacy,mark,"z"));
        var saved=input("{\"size\":192,\"x\":-16,\"z\":-8,\"step\":1}");
        var view=TerrainMapCard.view(saved,10,28,240,70,65,48);
        assertTrue(view.inside(view.screenX(-13),view.screenZ(-11)));
        assertEquals(-13,view.blockX(view.screenX(-13)));
        assertEquals(-11,view.blockZ(view.screenZ(-11)));
        assertFalse(view.inside(250,28));
    }
}

package top.goldgom.aibotassist.client;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ModelRoutingTest {
    @TempDir Path dir;
    private static JsonObject json(String text){return JsonParser.parseString(text).getAsJsonObject();}
    @Test void channelDefaultsAndRequestHeadersApplyOnlyToTokenNest(){
        var s=new ClientSettings();assertEquals("default",s.group);assertEquals("auto",s.modelProtocol);
        assertEquals("default",AiConnection.apiHttpRequest(s,"test","/models",null).headers().firstValue("X-TokenNest-Group").orElseThrow());
        s.group="vip";var body=new JsonObject();
        assertEquals("vip",AiConnection.apiHttpRequest(s,"test","/responses",body).headers().firstValue("X-TokenNest-Group").orElseThrow());
        assertEquals(TokenNestOAuth.ISSUER+"/api/oauth2/groups",AiConnection.apiHttpRequest(s,"test","/api/oauth2/groups",null).uri().toString());
        s.baseUrl="https://custom.example/v1";assertTrue(AiConnection.apiHttpRequest(s,"test","/models",null).headers().firstValue("X-TokenNest-Group").isEmpty());
    }
    @Test void endpointSelectionUsesMetadataAndReplacesUnavailableModel(){
        var catalog=json("""
            {"data":[{"id":"both-image-chat","supported_endpoint_types":["openai","openai-response"]},
             {"id":"response-model","supported_endpoint_types":["openai-response"]},
             {"id":"claude-only","supported_endpoint_types":["anthropic"]},
             {"id":"image-only","supported_endpoint_types":["image-generation"]}]}
            """);
        assertEquals(Map.of("both-image-chat","chat","response-model","responses"),AgentModels.catalog(catalog));
        assertEquals(Map.of("both-image-chat","responses","response-model","responses"),AgentModels.catalog(catalog,"responses"));
        assertEquals(Map.of("both-image-chat","chat"),AgentModels.catalog(catalog,"chat"));
        assertEquals("response-model",AgentModels.select("old-model",List.of("response-model")));
    }
    @Test void changingChannelInvalidatesCachedModelTypeWithoutClearingLogin()throws Exception{
        var s=new ClientSettings();var store=new LocalCredentials(dir);store.save(LocalCredentials.scope("world"),new LocalCredentials.Secret("key","","",0,s.baseUrl,s.clientId));
        List<String> paths=new ArrayList<>();
        var c=new AiConnection(store,(settings,form)->{throw new AssertionError();},(settings,token,path,body)->{
            paths.add(settings.group+path);
            if(path.equals("/models"))return json("{\"data\":[{\"id\":\"model\",\"supported_endpoint_types\":[\""+(settings.group.equals("default")?"openai":"openai-response")+"\"]}]}");
            if(path.equals("/responses"))return json("{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ready\"}]}]}");
            return json("{\"choices\":[{\"message\":{\"content\":\"ready\"}}]}");
        });
        try{c.enter("world",s);s.model="model";c.agentTurn(s,new JsonArray(),new JsonArray());s.group="vip";c.agentTurn(s,new JsonArray(),new JsonArray());
            assertEquals(List.of("default/models","default/chat/completions","vip/models","vip/responses"),paths);assertTrue(c.ready());
        }finally{c.logout();}
    }
    @Test void apiKeyCannotPretendToDiscoverOAuthGroups()throws Exception{
        var s=new ClientSettings();var c=new AiConnection(new LocalCredentials(dir),(settings,form)->{throw new AssertionError();},(settings,token,path,body)->{throw new AssertionError();});
        try{c.enter("world",s);c.setKey("test-key");assertThrows(IllegalStateException.class,()->c.listGroups(s));assertTrue(c.ready());}finally{c.logout();}
    }
    @Test void manualModelStillWorksWhenCustomProviderHasNoCatalog()throws Exception{
        var s=new ClientSettings();s.baseUrl="https://custom.example/v1";s.model="manual-model";
        var store=new LocalCredentials(dir);store.save(LocalCredentials.scope("world"),new LocalCredentials.Secret("key","","",0,s.baseUrl,s.clientId));
        List<String> paths=new ArrayList<>();
        var c=new AiConnection(store,(settings,form)->{throw new AssertionError();},(settings,token,path,body)->{
            paths.add(path);if(path.equals("/models"))throw new java.io.IOException("unsupported catalog");
            assertEquals("/chat/completions",path);assertEquals("manual-model",body.get("model").getAsString());return json("{\"choices\":[{\"message\":{\"content\":\"ready\"}}]}");
        });
        try{c.enter("world",s);c.agentTurn(s,new JsonArray(),new JsonArray());c.agentTurn(s,new JsonArray(),new JsonArray());assertEquals(List.of("/models","/chat/completions","/chat/completions"),paths);}finally{c.logout();}
    }
    @Test void oauthListsAuthorizedGroupsWithoutExposingOrReplacingCredentials()throws Exception{
        var s=new ClientSettings();var store=new LocalCredentials(dir);store.save(LocalCredentials.scope("world"),new LocalCredentials.Secret("","access","refresh",System.currentTimeMillis()+3600000,s.baseUrl,s.clientId));
        var c=new AiConnection(store,(settings,form)->{throw new AssertionError();},(settings,token,path,body)->{assertEquals("/api/oauth2/groups",path);assertEquals("access",token);return json("{\"success\":true,\"data\":{\"default\":{},\"vip\":{}}}");});
        try{c.enter("world",s);assertEquals(List.of("default","vip"),c.listGroups(s));assertEquals("refresh",store.load(LocalCredentials.scope("world")).refresh());}finally{c.logout();}
    }
    @Test void normalizesPastedEndpointSuffixesAndProbesConnectionLatency()throws Exception{
        assertEquals("https://openai.goldgom.top/v1",AiConnection.normalizeBaseUrl("  https://openai.goldgom.top/v1/chat/completions/ "));
        assertEquals("https://provider.example/v1",AiConnection.normalizeBaseUrl("https://provider.example/v1/responses"));
        var s=new ClientSettings();var store=new LocalCredentials(dir);
        store.save(LocalCredentials.scope("world"),new LocalCredentials.Secret("key","","",0,s.baseUrl,s.clientId));
        var c=new AiConnection(store,(settings,form)->{throw new AssertionError();},(settings,token,path,body)->
            json("{\"data\":[{\"id\":\"gpt-test\",\"supported_endpoint_types\":[\"openai-response\"]}]}"));
        try{
            c.enter("world",s);
            var probe=c.probe(s);
            assertTrue(probe.catalogSupported());
            assertEquals(1,probe.modelCount());
            assertEquals("gpt-test",probe.activeModel());
            assertEquals("responses",probe.protocol());
            assertTrue(probe.latencyMs()>=1);
            assertThrows(InterruptedException.class,()->c.agentTurn(s,new JsonArray(),new JsonArray(),()->true));
        }finally{c.logout();}
    }
    @Test void stalledHttpBodyStreamTimesOutCleanlyAndClosesSocketInsteadOfHanging()throws Exception{
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var streamClosed=new java.util.concurrent.CountDownLatch(1);
        server.createContext("/v1/chat/completions",exchange->{
            exchange.getResponseHeaders().set("Content-Type","text/event-stream");
            exchange.sendResponseHeaders(200,0);
            var out=exchange.getResponseBody();
            out.write("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"hi\"}}]}\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
            try{streamClosed.await(5,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException ignored){}
            try{out.close();}catch(Exception ignored){}
        });
        server.start();
        try{
            var client=java.net.http.HttpClient.newHttpClient();
            var req=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/v1/chat/completions"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build();
            long t0=System.currentTimeMillis();
            assertThrows(java.net.http.HttpTimeoutException.class,()->
                AiConnection.executeAsyncHttp(client,req,1_000_000,1500L,220L,3000L,()->false));
            long elapsed=System.currentTimeMillis()-t0;
            assertTrue(elapsed<2000L,"Idle chunk timeout should abort stalled stream quickly, took "+elapsed+"ms");
        }finally{
            streamClosed.countDown();
            server.stop(0);
        }
    }
    @Test void activeHeartbeatsNeverTimeoutRegardlessOfThinkingDurationUntilServerActuallyDies()throws Exception{
        var observedPings=new java.util.concurrent.atomic.AtomicInteger();
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        // Endpoint 1: thinks for 500ms (> 3x socketDeadTimeout=150ms) sending : ping every 45ms, then returns valid result!
        server.createContext("/v1/alive",exchange->{
            exchange.getResponseHeaders().set("Content-Type","text/event-stream");
            exchange.sendResponseHeaders(200,0);
            try(var out=exchange.getResponseBody()){
                for(int i=0;i<11;i++){
                    out.write(": ping\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(45);
                }
                out.write("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"deep-thought-complete\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
            }catch(Exception ignored){}
        });
        // Endpoint 2: sends 3 pings, then server hangs/dies completely without closing socket
        var releaseDead=new java.util.concurrent.CountDownLatch(1);
        server.createContext("/v1/dies",exchange->{
            exchange.getResponseHeaders().set("Content-Type","text/event-stream");
            exchange.sendResponseHeaders(200,0);
            try(var out=exchange.getResponseBody()){
                for(int i=0;i<3;i++){
                    out.write(": ping\n\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(40);
                }
                releaseDead.await(5,java.util.concurrent.TimeUnit.SECONDS);
            }catch(Exception ignored){}
        });
        server.start();
        try{
            var client=java.net.http.HttpClient.newHttpClient();
            var aliveReq=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/v1/alive"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build();
            var parsed=AiConnection.executeAsyncHttp(client,aliveReq,1_000_000,1000L,150L,(pings,bytes)->observedPings.set(pings),()->false);
            assertEquals("deep-thought-complete",top.goldgom.aibotassist.ModelProtocol.message("chat",parsed).get("content").getAsString());
            assertEquals(11,observedPings.get());

            var deadReq=java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/v1/dies"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build();
            var ex=assertThrows(java.net.http.HttpTimeoutException.class,()->
                AiConnection.executeAsyncHttp(client,deadReq,1_000_000,1000L,150L,(pings,bytes)->{},()->false));
            assertTrue(ex.getMessage().startsWith("socket_dead_timeout"),"Expected socket_dead_timeout when heartbeats stop, got: "+ex.getMessage());
            assertTrue(ex.getMessage().contains("pings=3"));
        }finally{
            releaseDead.countDown();
            server.stop(0);
        }
    }
    @Test void gatewayRecoveryAfterThreeFailuresKeepsPriorToolResultsInTheSameModelTurn() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<JsonObject> requests = new CopyOnWriteArrayList<>();
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                requests.add(json(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                if (requests.size() <= 3) {
                    exchange.sendResponseHeaders(requests.size() <= 2 ? 502 : 503, -1);
                    return;
                }
                byte[] reply = """
                    {"choices":[{"message":{"content":"继续使用已完成的工具结果"}}]}
                    """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        server.start();
        var settings = new ClientSettings();
        settings.baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        settings.model = "retry-test";
        settings.modelProtocol = "chat";
        var connection = new AiConnection(new LocalCredentials(dir));
        try {
            connection.enter("world", settings);
            connection.setKey("test-key");
            var messages = JsonParser.parseString("""
                [{"role":"user","content":"检查布局"},
                 {"role":"assistant","content":null,"tool_calls":[{"id":"observed","type":"function","function":{"name":"observe_world","arguments":"{}"}}]},
                 {"role":"tool","tool_call_id":"observed","content":"layout already checked"}]
                """).getAsJsonArray();
            var reply = connection.agentTurn(settings, messages, new JsonArray());
            assertEquals("继续使用已完成的工具结果", reply.get("content").getAsString());
            assertEquals(4, requests.size());
            for (JsonObject request : requests) assertEquals(messages, request.getAsJsonArray("messages"));
        } finally {
            connection.logout();
            server.stop(0);
        }
    }

    @Test void cancellingOrChangingConnectionDuringBackoffStopsBeforeTheNextRequest() throws Exception {
        var settings = new ClientSettings();
        settings.modelProtocol = "chat";
        var cancelled = new AtomicBoolean();
        var requests = new AtomicInteger();
        var connection = new AiConnection(new LocalCredentials(dir),
            (s, form) -> { throw new AssertionError(); }, (s, token, path, body) -> { throw new AssertionError(); },
            (s, token, path, body, streaming, liveness, stopped) -> {
                requests.incrementAndGet();
                throw new PiDiagnostics.HttpFailure(502);
            });
        try {
            connection.enter("world", settings);
            connection.setKey("first-key");
            assertThrows(InterruptedException.class, () -> connection.agentTurn(settings, new JsonArray(), new JsonArray(),
                cancelled::get, (pings, bytes) -> cancelled.set(true)));
            assertEquals(1, requests.get());

            assertThrows(InterruptedException.class, () -> connection.agentTurn(settings, new JsonArray(), new JsonArray(),
                () -> false, (pings, bytes) -> {
                    connection.enter("another-world", settings);
                    connection.setKey("second-key");
                }));
            assertEquals(2, requests.get());
        } finally {
            connection.logout();
        }
    }

    @Test void agentTurnRetriesAfterDeadSocketAndStripsUnsupportedReasoningEffortOn400()throws Exception{
        var s=new ClientSettings();s.model="gemini-4-neon";s.modelProtocol="chat";
        assertEquals("default",s.reasoningEffort);
        var store=new LocalCredentials(dir);
        store.save(LocalCredentials.scope("world"),new LocalCredentials.Secret("key","","",0,s.baseUrl,s.clientId));
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var c=new AiConnection(store,(settings,form)->{throw new AssertionError();},(settings,token,path,body)->{throw new AssertionError();},
            (settings,token,path,body,allowStream,liveness,cancelled)->{
                if(calls.incrementAndGet()==1)throw new java.net.http.HttpTimeoutException("socket_dead_timeout(socketIdle=60000ms)");
                liveness.onAlive(5,128L);
                return json("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"recovered-after-dead-socket\"}}]}");
            });
        try{
            c.enter("world",s);
            var reply=c.agentTurn(s,JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]").getAsJsonArray(),new JsonArray());
            assertEquals("recovered-after-dead-socket",reply.get("content").getAsString());
            assertEquals(2,calls.get());
        }finally{
            c.logout();
        }

        // Explicit reasoningEffort on a non-reasoning model falls back cleanly on HTTP 400
        s.model="custom-non-reasoning-v1";s.reasoningEffort="medium";
        List<Boolean> hadEffort=new ArrayList<>();
        var c2=new AiConnection(store,(settings,form)->{throw new AssertionError();},(settings,token,path,body)->{throw new AssertionError();},
            (settings,token,path,body,allowStream,liveness,cancelled)->{
                boolean present=body.has("reasoning_effort");
                hadEffort.add(present);
                if(present)throw new PiDiagnostics.HttpFailure(400);
                return json("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"plain-ok\"}}]}");
            });
        try{
            c2.enter("world",s);
            assertEquals("plain-ok",c2.agentTurn(s,JsonParser.parseString("[{\"role\":\"user\",\"content\":\"hi\"}]").getAsJsonArray(),new JsonArray()).get("content").getAsString());
            assertEquals(List.of(true,false),hadEffort);
        }finally{
            c2.logout();
        }

        // Native default on attempt 1; if thinking exhausts max_tokens (ThinkingLimitFailure), attempt 2 steps down to high + modular nudge
        s.model="gemini-4-neon";s.reasoningEffort="default";
        List<String> effortsSeen=new ArrayList<>();
        List<Integer> msgCountsSeen=new ArrayList<>();
        var c3=new AiConnection(store,(settings,form)->{throw new AssertionError();},(settings,token,path,body)->{throw new AssertionError();},
            (settings,token,path,body,allowStream,liveness,cancelled)->{
                effortsSeen.add(body.has("reasoning_effort")?body.get("reasoning_effort").getAsString():"none");
                msgCountsSeen.add(body.getAsJsonArray("messages").size());
                assertEquals(65536,body.get("max_tokens").getAsInt());
                if(effortsSeen.size()==1){
                    throw new top.goldgom.aibotassist.ModelProtocol.ThinkingLimitFailure("模型深度思考耗尽了单轮输出 token 上限（思考 65536 / 输出上限 65536 tokens）");
                }
                return json("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"stage-1-screen-built\"}}]}");
            });
        try{
            c3.enter("world",s);
            var recovered=c3.agentTurn(s,JsonParser.parseString("[{\"role\":\"user\",\"content\":\"build dot matrix\"}]").getAsJsonArray(),new JsonArray());
            assertEquals("stage-1-screen-built",recovered.get("content").getAsString());
            assertEquals(List.of("none","high"),effortsSeen);
            assertEquals(List.of(1,2),msgCountsSeen);
        }finally{
            c3.logout();
        }
    }
}

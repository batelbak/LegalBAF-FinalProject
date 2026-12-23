package ac.qbaf.legalsim.llm;

import ac.qbaf.legalsim.agents.DefenseAgent;
import ac.qbaf.legalsim.agents.JudgeAgent;
import ac.qbaf.legalsim.agents.JudgeAgent.Assessment;
import ac.qbaf.legalsim.agents.PartyAgent.Draft;
import ac.qbaf.legalsim.agents.PartyAgent.Move;
import ac.qbaf.legalsim.agents.ProsecutorAgent;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.simulation.TrialSimulation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ollama מול שרת מזויף שמדבר באותו פרוטוקול (POST /api/chat). */
class OllamaTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private final List<JsonNode> requests = new ArrayList<>();

    /** answer: מקבל את הבקשה ומחזיר {status, body}. */
    private String start(Function<JsonNode, Object[]> answer) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/chat", exchange -> {
            JsonNode request = JSON.readTree(exchange.getRequestBody());
            synchronized (requests) {
                requests.add(request);
            }
            Object[] reply = answer.apply(request);
            send(exchange, (Integer) reply[0], (String) reply[1]);
        });
        server.start();
        return "http://localhost:" + server.getAddress().getPort();
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static Object[] content(String json) {
        try {
            return new Object[]{200, JSON.writeValueAsString(Map.of(
                    "message", Map.of("role", "assistant", "content", json), "done", true))};
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsSchemaContextAndTemperatureAndParsesTheAnswer() throws IOException {
        String host = start(request -> content("{\"arguments\":[{\"text\":\"one\",\"targets\":[\"V\"],\"reuse\":\"\"},{\"text\":\"two\",\"targets\":[\"P1\",\"V\"],\"reuse\":\"\"}]}"));
        Ollama ollama = new Ollama(host, "gemma4:12b", false);

        Move move = ollama.structured("system", "x".repeat(40_000), Move.class, 0.7);

        assertEquals(List.of("one", "two"), move.arguments().stream().map(Draft::text).toList());
        assertEquals(List.of("P1", "V"), move.arguments().get(1).targets());
        JsonNode request = requests.get(0);
        assertEquals("gemma4:12b", request.path("model").asText());
        assertFalse(request.path("stream").asBoolean());
        assertFalse(request.path("think").asBoolean());
        assertEquals("system", request.path("messages").get(0).path("role").asText());
        assertEquals(0.7, request.path("options").path("temperature").asDouble(), 1e-9);
        // 40000 תווים ≈ 13.3K טוקנים + 4K לתשובה → 32K
        assertEquals(32768, request.path("options").path("num_ctx").asInt());
        JsonNode schema = request.path("format");
        assertEquals("object", schema.path("type").asText());
        assertEquals("array", schema.path("properties").path("arguments").path("type").asText());
        JsonNode item = schema.path("properties").path("arguments").path("items");
        assertEquals("object", item.path("type").asText());
        assertTrue(item.path("properties").path("text").path("description").asText().contains("self-contained"));
        assertEquals("array", item.path("properties").path("targets").path("type").asText());
        assertTrue(item.path("properties").path("targets").path("description").asText().contains("no violation"));
        assertEquals(List.of("text", "targets", "reuse"), JSON.convertValue(item.path("required"), List.class));
    }

    @Test
    void putsTheFactsFirstSoThatCallsOnOneCaseShareTheirBeginning() throws IOException {
        String host = start(request -> content("{\"arguments\":[]}"));
        Ollama ollama = new Ollama(host, "m", false);

        ollama.structured("role one", "<facts>\nF\n</facts>\n\nrest", Move.class, 0.0);

        JsonNode messages = requests.get(0).path("messages");
        assertEquals("<facts>\nF\n</facts>\n\nrole one", messages.get(0).path("content").asText());
        assertEquals("rest", messages.get(1).path("content").asText());
    }

    /** מצב חשיבה: התשובה מגיעה בזרם, החשיבה נשמרת בנפרד, ותשובה שנקטעה או שהחשיבה מילאה אותה לא מתקבלת. */
    @Test
    void thinkingIsStreamedAndKeptApartFromTheAnswer() throws IOException {
        String cut = "{\"message\":{\"thinking\":\"only thoughts\"},\"done\":false}\n"
                + "{\"message\":{\"content\":\"\"},\"done\":true,\"done_reason\":\"length\"}\n";
        String good = "{\"message\":{\"thinking\":\"first \"},\"done\":false}\n{\"message\":{\"thinking\":\"second\"},\"done\":false}\n"
                + "{\"message\":{\"content\":\"{\\\"argu\"},\"done\":false}\n{\"message\":{\"content\":\"ments\\\":[]}\"},\"done\":false}\n"
                + "{\"message\":{\"content\":\"\"},\"done\":true,\"eval_count\":7}\n";
        String host = start(request -> new Object[]{200, requests.size() == 1 ? cut : good});
        Ollama ollama = new Ollama(host, "m", true);

        assertEquals(List.of(), ollama.structured("s", "u", Move.class, 0.0).arguments());

        assertEquals(List.of("only thoughts", "first second"), ollama.takeThoughts());
        assertEquals(List.of(), ollama.takeThoughts());
        assertTrue(requests.get(0).path("stream").asBoolean());
        assertTrue(requests.get(0).path("think").asBoolean());
        assertTrue(ollama.usage().startsWith("2 calls"));
        org.junit.jupiter.api.Assertions.assertNull(Ollama.joined(good.substring(0, good.indexOf("ments"))
                .replaceAll("\n[^\n]*$", "\n")));
        org.junit.jupiter.api.Assertions.assertNull(Ollama.joined("{\"error\":\"CUDA error\"}\n"));
    }

    @Test
    void releasesTheModelWhenARunIsOver() throws IOException {
        String host = start(request -> content("{}"));
        List<JsonNode> released = new ArrayList<>();
        server.createContext("/api/generate", exchange -> {
            released.add(JSON.readTree(exchange.getRequestBody()));
            send(exchange, 200, "{}");
        });

        new Ollama(host, "m", false).release();

        assertEquals("m", released.get(0).path("model").asText());
        assertEquals(0, released.get(0).path("keep_alive").asInt(-1));
        stop();
        new Ollama(host, "m", false).release();   // שרת סגור: לא זורק
    }

    /** בקשה שנתקעת כי החיבור נפל, אחר כך שרת סגור, ואז השרת חוזר: אותה בקשה ממשיכה לבד. */
    @Test
    void aLongRunWaitsForTheServerAndContinues() throws Exception {
        java.net.ServerSocket dead = new java.net.ServerSocket(0);   // מקבל חיבור ואף פעם לא עונה
        int port = dead.getLocalPort();
        Ollama ollama = new Ollama("http://localhost:" + port, "m", false);
        ollama.waitForServer(java.time.Duration.ofMillis(200), java.time.Duration.ofMillis(50));
        var answer = java.util.concurrent.CompletableFuture.supplyAsync(
                () -> ollama.structured("s", "u", Move.class, 0.0));
        Thread.sleep(500);
        assertFalse(answer.isDone());
        dead.close();   // עכשיו החיבור נדחה
        Thread.sleep(500);
        assertFalse(answer.isDone());

        server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", port), 0);
        server.createContext("/api/chat", exchange -> {
            byte[] body = ((String) content("{\"arguments\":[{\"text\":\"ok\",\"targets\":[\"V\"],\"reuse\":\"\"}]}")[1]).getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        assertEquals("ok", answer.get(60, java.util.concurrent.TimeUnit.SECONDS).arguments().get(0).text());
    }

    /** ה-VPN נופל באמצע בקשה: אין תשובה ואין שגיאה. הבדיקות נכשלות, הבקשה ננטשת ונשלחת שוב. */
    @Test
    void aLongRunGivesUpOnASilentRequestWhenTheServerIsUnreachable() throws Exception {
        java.util.concurrent.atomic.AtomicInteger chats = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.CountDownLatch never = new java.util.concurrent.CountDownLatch(1);
        server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0);
        var threads = java.util.concurrent.Executors.newCachedThreadPool();
        server.setExecutor(threads);
        server.createContext("/api/version", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.createContext("/api/chat", exchange -> {
            if (chats.incrementAndGet() == 1) {
                try {
                    never.await();
                } catch (InterruptedException e) {
                    return;
                }
            }
            byte[] body = ((String) content("{\"arguments\":[]}")[1]).getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        Ollama ollama = new Ollama("http://localhost:" + server.getAddress().getPort(), "m", false);
        ollama.waitForServer(java.time.Duration.ofMillis(50), java.time.Duration.ofMillis(100));

        try {
            assertTrue(java.util.concurrent.CompletableFuture.supplyAsync(
                            () -> ollama.structured("s", "u", Move.class, 0.0))
                    .get(20, java.util.concurrent.TimeUnit.SECONDS).arguments().isEmpty());
            assertEquals(2, chats.get());
        } finally {
            never.countDown();
            threads.shutdownNow();
        }
    }

    /** מודל שקורס כל פעם: מפסיקים אחרי שלוש, במקום לחזור עליו בלי סוף. */
    @Test
    void aLongRunStopsUsingAModelThatKeepsCrashing() throws IOException {
        String host = start(request -> new Object[]{500, "{\"error\":\"model runner has unexpectedly stopped: CUDA error\"}"});
        Ollama ollama = new Ollama(host, "m", false);
        ollama.waitForServer(java.time.Duration.ofMillis(10), java.time.Duration.ofSeconds(5));

        ModelStoppedException e = assertThrows(ModelStoppedException.class,
                () -> ollama.structured("s", "u", Move.class, 0.0));

        assertTrue(e.getMessage().contains("CUDA error"));
        assertEquals(3, requests.stream().filter(r -> r.has("messages")).count());
    }

    @Test
    void contextGrowsWithThePromptWithinLimits() {
        assertEquals(8192, Ollama.contextFor(100));
        assertEquals(16384, Ollama.contextFor(14_000));
        assertEquals(131072, Ollama.contextFor(10_000_000));
    }

    @Test
    void retriesInvalidJsonThenSucceeds() throws IOException {
        int[] calls = {0};
        String host = start(request -> ++calls[0] == 1 ? content("{\"arguments\": [{\"text\": \"cut off") : content("{\"arguments\":[{\"text\":\"ok\",\"targets\":[\"V\"],\"reuse\":\"\"}]}"));

        Move move = new Ollama(host, "m", false).structured("s", "u", Move.class, 0.0);

        assertEquals("ok", move.arguments().get(0).text());
        assertEquals(2, calls[0]);
    }

    @Test
    void explainsAMissingModelAndAStoppedServer() throws IOException {
        String host = start(request -> new Object[]{404, "{\"error\":\"model 'gemma4:12b' not found\"}"});

        IllegalStateException missing = assertThrows(IllegalStateException.class,
                () -> new Ollama(host, "gemma4:12b", false).structured("s", "u", Move.class, 0.0));
        assertTrue(missing.getMessage().contains("ollama pull gemma4:12b"));

        server.stop(0);
        IllegalStateException stopped = assertThrows(IllegalStateException.class,
                () -> new Ollama(host, "gemma4:12b", false).structured("s", "u", Move.class, 0.0));
        assertTrue(stopped.getMessage().contains("not running"));
    }

    /** הסימולציה המלאה דרך Ollama: הסכמות של Move ו-Assessment עוברות בפרוטוקול ונקראות חזרה. */
    @Test
    void fullSimulationRunsThroughOllama() throws IOException {
        Pattern argumentLine = Pattern.compile("^([PD]\\d+) \\((applicant|government)\\)", Pattern.MULTILINE);
        String host = start(request -> {
            JsonNode properties = request.path("format").path("properties");
            String user = request.path("messages").get(1).path("content").asText();
            if (properties.has("arguments")) {
                boolean applicant = user.contains("You speak for the applicant");
                return content(applicant ? "{\"arguments\":[{\"text\":\"press freedom\",\"targets\":[\"V\"],\"reuse\":\"\"},{\"text\":\"fine too heavy\",\"targets\":[\"V\"],\"reuse\":\"\"}]}"
                        : "{\"arguments\":[{\"text\":\"insulting words\",\"targets\":[\"P1\"],\"reuse\":\"\"}]}");
            }
            StringBuilder scores = new StringBuilder("{\"scores\":[");
            Matcher m = argumentLine.matcher(user.substring(user.indexOf("<arguments to assess>")));
            boolean first = true;
            while (m.find()) {
                scores.append(first ? "" : ",").append("{\"argumentId\":\"").append(m.group(1))
                        .append("\",\"factor\":\"public_interest\",\"strength\":0.5,\"duplicateOf\":\"\",\"rationale\":\"r\"}");
                first = false;
            }
            return content(scores.append("]}").toString());
        });
        Ollama ollama = new Ollama(host, "gemma4:12b", false);
        TrialSimulation simulation = new TrialSimulation(
                new ProsecutorAgent(m -> ollama.structured("p", m, Move.class, Llm.CREATIVE)),
                new DefenseAgent(m -> ollama.structured("d", m, Move.class, Llm.CREATIVE)),
                new JudgeAgent(m -> ollama.structured("j", m, Assessment.class, Llm.PRECISE)));
        LegalCase legalCase = new LegalCase("001-1", "X v. Y", "facts", List.of("a"), List.of("g"), true,
                LegalCase.VIOLATION);

        TrialSimulation.Result result = simulation.run(legalCase, 2);

        // 2 סבבים × (תביעה + הגנה + שופט)
        assertEquals(6, requests.size());
        assertEquals(6, result.transcript().size());
        assertEquals(LegalCase.VIOLATION, result.predicted());
        // P1 מותקף פעמיים (0.5, 0.5) → 0.125; תומכי V: 0.125, 0.5, 0.5, 0.5 → σ(V) = 0.9453125
        assertEquals(0.9453125, result.violationStrength(), 1e-9);
        assertEquals("P1", result.transcript().get(2).edges().get(0).to());
        JsonNode judgeSchema = requests.get(2).path("format").path("properties").path("scores").path("items");
        assertEquals("number", judgeSchema.path("properties").path("strength").path("type").asText());
        assertEquals(List.of("argumentId", "rationale", "factor", "secondFactor", "concession", "strength", "duplicateOf"),
                JSON.convertValue(judgeSchema.path("required"), List.class));
    }
}

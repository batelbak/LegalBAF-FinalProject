package ac.qbaf.legalsim.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * מודל דרך Ollama, מקומי או בשרת הפקולטה (https://ollama.com), עם structured outputs: התשובה חייבת להתאים ל-JSON Schema
 * שנגזר מהמחלקה, ולכן היא תמיד JSON תקין במבנה הנכון.
 * <p>
 * חלון ההקשר (num_ctx) מחושב לפי אורך ההודעה. ברירת המחדל של Ollama קטנה, והוא חותך הודעות ארוכות בשקט.
 */
public final class Ollama {
    private static final ObjectMapper JSON = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private static final int MIN_CONTEXT = 8192;
    /** בשרת הפקולטה החלון קבוע: כל שינוי שלו טוען את המודל מחדש (עד דקה וחצי). מספיק לתיק הארוך ביותר. */
    private static final int FACULTY_CONTEXT = 32768;
    /** תקרה לתשובה אחת, כדי שמודל שנתקע בלולאה לא ירוץ עד סוף החלון. */
    private static final int MAX_ANSWER_TOKENS = 8192;
    /** במצב חשיבה התקרה כוללת גם את החשיבה. יחד עם התיק הארוך ביותר זה עדיין נכנס בחלון של השרת. */
    private static final int MAX_THINKING_TOKENS = 20480;
    private static final int MAX_CONTEXT = 131072;
    /** מקום לתשובה עצמה (ולחשיבה, אם מופעלת). */
    private static final int OUTPUT_TOKENS = 4096;
    private static final int ATTEMPTS = 3;
    /** ריצה ארוכה: כמה בדיקות רצופות נכשלות לפני שמוותרים על בקשה, וכמה פעמים חוזרים אחרי שגיאת שרת. */
    private static final int FAILED_PROBES = 4;
    private static final int SERVER_ERRORS = 60;
    private static final String FACTS_END = "</facts>\n\n";

    private final String host;
    private final String model;
    private final boolean think;
    private final int minContext;
    private final String certSha256;
    private volatile HttpClient http;
    /** null: שגיאת רשת נזרקת מיד (האתר). אחרת: כמה זמן לחכות לשרת לפני שמנסים שוב (ריצות ארוכות). */
    private volatile Duration retryEvery;
    private volatile Duration probeEvery;
    /** רק בריצות ארוכות, יחד עם retryEvery. */
    private volatile ModelGuard guard;
    /** מה המודל כתב לעצמו בקריאות של ה-thread הזה, מאז takeThoughts האחרון. */
    private final ThreadLocal<List<String>> thoughts = ThreadLocal.withInitial(ArrayList::new);
    private long calls;
    private double loadSeconds;
    private double promptSeconds;
    private double answerSeconds;
    private long promptTokens;
    private long answerTokens;

    public Ollama(String host, String model, boolean think) {
        this(host, model, think, null);
    }

    /** certSha256: טביעת התעודה היחידה שמתקבלת מהשרת, או null לבדיקה הרגילה של Java. */
    public Ollama(String host, String model, boolean think, String certSha256) {
        this.certSha256 = certSha256;
        this.http = client();
        this.host = host.endsWith("/") ? host.substring(0, host.length() - 1) : host;
        this.model = model;
        this.think = think;
        this.minContext = this.host.startsWith(Llm.FACULTY_HOST) ? FACULTY_CONTEXT : MIN_CONTEXT;
    }

    private HttpClient client() {
        HttpClient.Builder client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10));
        if (certSha256 != null) {
            client.sslContext(PinnedCertificate.context(certSha256));
        }
        return client.build();
    }

    /**
     * לריצות ארוכות: כשה-VPN או השרת נופלים, מחכים וחוזרים על אותה בקשה במקום להיכשל. תשובה חלקית אף פעם לא
     * חוזרת מכאן, ולכן שום דבר שבור לא נשמר. probe: כל כמה זמן בודקים באמצע בקשה שהשרת עוד נגיש.
     */
    public void waitForServer(Duration retry, Duration probe) {
        this.probeEvery = probe;
        this.guard = new ModelGuard(sizeGb(), retry.toMillis() / 2000.0);
        this.retryEvery = retry;
    }

    /** גודל המודל על השרת, או 0 כשאי אפשר לבדוק כרגע. */
    private double sizeGb() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(host + "/api/tags"))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            for (JsonNode m : JSON.readTree(http.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body()).path("models")) {
                if (m.path("name").asText().equals(model)) {
                    return m.path("size").asDouble() / 1e9;
                }
            }
        } catch (IOException e) {
            return 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return 0;
    }

    /** מה עלו הקריאות מאז הקריאה הקודמת ל-usage: לשורת סיכום לכל תיק. */
    public synchronized String usage() {
        String text = "%d calls: load %.0fs, reading %d tokens %.0fs, writing %d tokens %.0fs".formatted(
                calls, loadSeconds, promptTokens, promptSeconds, answerTokens, answerSeconds);
        calls = promptTokens = answerTokens = 0;
        loadSeconds = promptSeconds = answerSeconds = 0;
        return text;
    }

    public String model() {
        return model;
    }

    /** האם שרת Ollama רץ והמודל מותקן. בדיקה מהירה (עד כשתי שניות), לא זורקת. */
    public boolean installed() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(host + "/api/tags"))
                    .timeout(Duration.ofSeconds(2)).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return false;
            }
            for (JsonNode m : JSON.readTree(response.body()).path("models")) {
                String name = m.path("name").asText();
                if (name.equals(model) || name.equals(model + ":latest")) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public <T> T structured(String systemPrompt, String userMessage, Class<T> type, double temperature) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            // בטמפרטורה 0 אותה בקשה מחזירה אותה תשובה פגומה, ולכן כל ניסיון נוסף קצת יותר חופשי
            String content = chat(requestBody(systemPrompt, userMessage, type, temperature + 0.2 * (attempt - 1)));
            try {
                return JSON.readValue(content, type);
            } catch (JsonProcessingException e) {
                // נדיר עם structured outputs (למשל תשובה שנחתכה): מנסים שוב
                last = new IllegalStateException("Model " + model + " returned invalid JSON: " + e.getOriginalMessage());
                if (think) {
                    System.out.println("  thinking: attempt " + attempt + " gave no valid answer (" + content.length()
                            + " characters)");
                }
            }
        }
        throw last;
    }

    String requestBody(String systemPrompt, String userMessage, Class<?> type, double temperature) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("temperature", temperature);
        options.put("num_ctx", Math.max(minContext, contextFor(systemPrompt.length() + userMessage.length())));
        options.put("num_predict", think ? MAX_THINKING_TOKENS : MAX_ANSWER_TOKENS);
        // העובדות בתחילת ההודעה הראשונה, לפני התפקיד: כך כל הקריאות של אותו תיק מתחילות באותו טקסט והשרת
        // לא קורא אותו שוב
        int end = userMessage.startsWith("<facts>") ? userMessage.indexOf(FACTS_END) : -1;
        if (end >= 0) {
            systemPrompt = userMessage.substring(0, end + FACTS_END.length()) + systemPrompt;
            userMessage = userMessage.substring(end + FACTS_END.length());
        }

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userMessage)));
        request.put("format", JsonSchemas.of(type));
        // חשיבה יכולה לקחת יותר מעשר דקות, והשרת שלפני Ollama מנתק בקשה ששותקת כל כך הרבה זמן. בזרם הוא רואה
        // שהתשובה מתקדמת
        request.put("stream", think);
        request.put("think", think);
        request.put("keep_alive", "30m");
        request.put("options", options);
        try {
            return JSON.writeValueAsString(request);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** הערכה זהירה: כ-3 תווים לטוקן, ועוד מקום לתשובה. מעוגל לחזקה של 2. */
    static int contextFor(int promptChars) {
        int needed = promptChars / 3 + OUTPUT_TOKENS;
        int context = MIN_CONTEXT;
        while (context < needed && context < MAX_CONTEXT) {
            context *= 2;
        }
        return context;
    }

    private String chat(String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(host + "/api/chat"))
                .header("Content-Type", "application/json")
                // מודל שחלקו ב-RAM יכול לחשוב כמה דקות על שקילה של 20 טיעונים
                .timeout(Duration.ofMinutes(30))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = retryEvery == null
                    ? http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    : sendPatiently(request);
        } catch (ConnectException | HttpConnectTimeoutException e) {
            throw new IllegalStateException(host.startsWith(Llm.FACULTY_HOST)
                    ? "Cannot reach the faculty Ollama server at " + host + ". Connect to the university VPN and try again."
                    : "Ollama is not running at " + host + ". Start it (the Ollama app, or 'ollama serve') and try again.");
        } catch (IOException e) {
            throw new IllegalStateException("Ollama request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Ollama", e);
        }

        JsonNode json;
        try {
            json = think && response.statusCode() == 200 ? joined(response.body()) : JSON.readTree(response.body());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Ollama returned HTTP " + response.statusCode() + ": " + response.body());
        }
        if (response.statusCode() != 200) {
            String error = json.path("error").asText(response.body());
            if (response.statusCode() == 404 && error.contains("not found")) {
                throw new IllegalStateException(host.startsWith(Llm.FACULTY_HOST)
                        ? "Model " + model + " is not installed on the faculty server"
                        : "Model " + model + " is not installed. Run: ollama pull " + model);
            }
            throw new IllegalStateException("Ollama returned HTTP " + response.statusCode() + ": " + error);
        }
        String content = json.path("message").path("content").asText("");
        if (think) {
            thoughts.get().add(json.path("message").path("thinking").asText(""));
        }
        // חשיבה שמילאה את כל המקום: structured מנסה שוב
        if (content.isBlank() && !think) {
            throw new IllegalStateException("Model " + model + " returned an empty answer (done_reason: "
                    + json.path("done_reason").asText("?") + ")");
        }
        count(json);
        return content;
    }

    /** תשובה בזרם (שורת JSON לכל קטע) כתשובה אחת, כמו שהיא מגיעה בלי זרם. null כשהזרם נקטע לפני הסוף. */
    static JsonNode joined(String body) throws JsonProcessingException {
        StringBuilder content = new StringBuilder();
        StringBuilder thinking = new StringBuilder();
        for (String line : body.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode part = JSON.readTree(line);
            content.append(part.path("message").path("content").asText(""));
            thinking.append(part.path("message").path("thinking").asText(""));
            if (part.path("done").asBoolean()) {
                ObjectNode whole = (ObjectNode) part;
                whole.putObject("message").put("content", content.toString()).put("thinking", thinking.toString());
                return whole;
            }
            if (part.has("error")) {
                return null;
            }
        }
        return null;
    }

    private static boolean complete(String body) {
        try {
            return joined(body) != null;
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    /** החשיבה של המודל בקריאות של ה-thread הזה, לפי הסדר. ריק כשמצב חשיבה כבוי. */
    public List<String> takeThoughts() {
        List<String> taken = thoughts.get();
        thoughts.remove();
        return taken;
    }

    private synchronized void count(JsonNode json) {
        calls++;
        loadSeconds += json.path("load_duration").asLong() / 1e9;
        promptTokens += json.path("prompt_eval_count").asLong();
        promptSeconds += json.path("prompt_eval_duration").asLong() / 1e9;
        answerTokens += json.path("eval_count").asLong();
        answerSeconds += json.path("eval_duration").asLong() / 1e9;
        if (guard != null) {
            guard.answered((json.path("prompt_eval_duration").asLong() + json.path("eval_duration").asLong()) / 1e9);
        }
    }

    /** חוזר על הבקשה עד שמגיעה תשובה שלמה. שגיאת שרת (5xx) חוזרת מספר מוגבל של פעמים. */
    private HttpResponse<String> sendPatiently(HttpRequest request) throws InterruptedException {
        int serverErrors = 0;
        while (true) {
            if (guard.stopped() != null) {
                throw new ModelStoppedException(model, guard.stopped());
            }
            String problem;
            try {
                HttpResponse<String> response = sendWatched(request);
                boolean broken = think && response.statusCode() == 200 && !complete(response.body());
                if (response.statusCode() < 500 && !broken) {
                    return response;
                }
                problem = broken ? "the answer broke off" : "HTTP " + response.statusCode() + " " + response.body().strip();
                // 500: המודל עצמו קרס (למשל CUDA error). שאר השגיאות הן של השרת שלפניו, ולא אשמת המודל
                if (response.statusCode() == 500) {
                    guard.crashed(response.body().strip());
                } else if (broken) {
                    guard.crashed(response.body().substring(Math.max(0, response.body().length() - 200)));
                } else if (++serverErrors > SERVER_ERRORS) {
                    return response;
                }
            } catch (TooSlowException e) {
                problem = e.getMessage();
                guard.tooSlow(e.seconds);
            } catch (IOException e) {
                problem = e.toString();
            }
            if (guard.stopped() != null) {
                continue;
            }
            System.out.println(java.time.LocalTime.now().withNano(0) + "  no answer from " + host + " (" + problem
                    + "). Trying again in " + retryEvery.toSeconds() + "s");
            Thread.sleep(retryEvery.toMillis());
            // חיבור חדש: חיבור ישן שה-VPN ניתק יכול להישאר תקוע
            http = client();
        }
    }

    /** שולח ובודק תוך כדי שהשרת נגיש. VPN שנופל באמצע בקשה לא מחזיר שגיאה, ובלי הבדיקה היינו מחכים חצי שעה. */
    private HttpResponse<String> sendWatched(HttpRequest request) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<String>> answer =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int failed = 0;
        double limit = guard.limitSeconds();
        double waited = 0;
        while (true) {
            try {
                return answer.get(probeEvery.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                boolean reachable = reachable();
                failed = reachable ? 0 : failed + 1;
                // זמן שבו ה-VPN מנותק לא נחשב לחובת המודל
                waited += reachable ? probeEvery.toMillis() / 1000.0 : 0;
                if (waited > limit) {
                    answer.cancel(true);
                    throw new TooSlowException(waited);
                }
                if (failed >= FAILED_PROBES) {
                    answer.cancel(true);
                    throw new HttpTimeoutException("the connection was lost during a request");
                }
            } catch (ExecutionException e) {
                throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
            } catch (InterruptedException e) {
                answer.cancel(true);
                throw e;
            }
        }
    }

    private static final class TooSlowException extends IOException {
        private final double seconds;

        TooSlowException(double seconds) {
            super("no answer after %.0f seconds".formatted(seconds));
            this.seconds = seconds;
        }
    }

    /** מפנה את המודל מהשרת. בלי זה הוא נשאר טעון עוד 30 דקות, ומי שמבקש בינתיים מודל אחר מחכה. כישלון כאן לא חשוב. */
    public void release() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(host + "/api/generate"))
                    .header("Content-Type", "application/json").timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(
                            JSON.writeValueAsString(Map.of("model", model, "keep_alive", 0)))).build();
            client().send(request, HttpResponse.BodyHandlers.discarding());
        } catch (IOException e) {
            System.out.println("could not release " + model + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean reachable() throws InterruptedException {
        try {
            HttpRequest probe = HttpRequest.newBuilder(URI.create(host + "/api/version"))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            return client().send(probe, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (IOException e) {
            return false;
        }
    }
}

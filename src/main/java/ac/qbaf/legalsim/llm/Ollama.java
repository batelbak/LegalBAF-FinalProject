package ac.qbaf.legalsim.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private static final int MAX_CONTEXT = 131072;
    /** מקום לתשובה עצמה (ולחשיבה, אם מופעלת). */
    private static final int OUTPUT_TOKENS = 4096;
    private static final int ATTEMPTS = 3;
    private static final String FACTS_END = "</facts>\n\n";

    private final String host;
    private final String model;
    private final boolean think;
    private final int minContext;
    private final HttpClient http;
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
        HttpClient.Builder client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10));
        if (certSha256 != null) {
            client.sslContext(PinnedCertificate.context(certSha256));
        }
        this.http = client.build();
        this.host = host.endsWith("/") ? host.substring(0, host.length() - 1) : host;
        this.model = model;
        this.think = think;
        this.minContext = this.host.startsWith(Llm.FACULTY_HOST) ? FACULTY_CONTEXT : MIN_CONTEXT;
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
            }
        }
        throw last;
    }

    String requestBody(String systemPrompt, String userMessage, Class<?> type, double temperature) {
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("temperature", temperature);
        options.put("num_ctx", Math.max(minContext, contextFor(systemPrompt.length() + userMessage.length())));
        options.put("num_predict", MAX_ANSWER_TOKENS);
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
        request.put("stream", false);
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
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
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
            json = JSON.readTree(response.body());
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
        if (content.isBlank()) {
            throw new IllegalStateException("Model " + model + " returned an empty answer (done_reason: "
                    + json.path("done_reason").asText("?") + ")");
        }
        count(json);
        return content;
    }

    private synchronized void count(JsonNode json) {
        calls++;
        loadSeconds += json.path("load_duration").asLong() / 1e9;
        promptTokens += json.path("prompt_eval_count").asLong();
        promptSeconds += json.path("prompt_eval_duration").asLong() / 1e9;
        answerTokens += json.path("eval_count").asLong();
        answerSeconds += json.path("eval_duration").asLong() / 1e9;
    }
}

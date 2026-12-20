package ac.qbaf.legalsim.web;

import ac.qbaf.legalsim.agents.Language;
import ac.qbaf.legalsim.llm.Llm;
import ac.qbaf.legalsim.qbaf.QbafSemantics;
import ac.qbaf.legalsim.simulation.TrialSimulation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ה-REST API שהפרונטאנד קורא לו. כל התשובות ב-JSON.
 * <pre>
 * GET  /api/health
 * GET  /api/cases
 * POST /api/cases                       {url} — טוען תיק מ-HUDOC (מוריד, מחלץ ושומר); נשאר ברשימה
 * GET  /api/cases/{id}
 * GET  /api/cases/{id}/hearing[?demo=true&language=he]  מצב א': הטענות האמיתיות והשקילה של השופט (demo: מזויף, בלי מודל)
 * GET  /api/cases/{id}/tipping-points   501 עד שיש TippingPointAnalyzer
 * POST /api/simulations                 {caseId, rounds, fresh?, demo?} — הסימולציה האדברסרית (שמורה אם יש)
 * POST /api/strategy                    {caseId, side, text} — 501 עד שיש LitigationStrategy
 * POST /api/user-hearing               {facts?, applicant: [...], government: [...], demo?} — פונקציונליות 2:
 *                                       הטיעונים של המשתמש לשני הצדדים, בלי תיק. הסוכנים מקשרים, השופט שוקל,
 *                                       ומוחזר דיון כמו בפסק דין
 * POST /api/interactive                 {facts?, side, demo?, language?} — פונקציונליות 3: דיון מול הסוכן היריב, בלי תיק
 * POST /api/interactive/{id}/argument   {text} — טיעון של המשתמש; מוחזרים האירועים החדשים, כולל תשובת הסוכן
 * POST /api/interactive/{id}/close      ההכרעה ונקודות המפנה
 * </pre>
 */
public class ApiHandler implements HttpHandler {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern CASE_PATH = Pattern.compile("/api/cases/([^/]+)(/[a-z-]+)?/?");

    private static final Pattern LIVE_PATH = Pattern.compile("/api/interactive/([0-9a-f-]+)/(argument|close)");

    private final CaseService cases;

    public ApiHandler(CaseService cases) {
        this.cases = cases;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            Object body = route(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), exchange);
            send(exchange, 200, body);
        } catch (CaseService.NotFoundException e) {
            send(exchange, 404, error("not_found", e.getMessage()));
        } catch (UnsupportedOperationException e) {
            send(exchange, 501, error("not_implemented", "This part of the system is not implemented yet."));
        } catch (BadRequestException e) {
            send(exchange, 400, error("bad_request", e.getMessage()));
        } catch (Exception e) {
            send(exchange, 500, error("server_error", String.valueOf(e.getMessage())));
        } finally {
            exchange.close();
        }
    }

    private Object route(String method, String path, HttpExchange exchange) throws IOException {
        if (path.equals("/api/health")) {
            return Map.of("status", "ok", "model", Llm.model(), "modelAvailable", Llm.available(),
                    "semantics", QbafSemantics.configured().name());
        }
        if (path.equals("/api/cases") || path.equals("/api/cases/")) {
            if (method.equals("POST")) {
                try {
                    return cases.importCase(text(readBody(exchange), "url"));
                } catch (IllegalArgumentException e) {
                    throw new BadRequestException(e.getMessage());
                }
            }
            requireMethod(method, "GET");
            return cases.list();
        }
        Matcher m = CASE_PATH.matcher(path);
        if (m.matches()) {
            requireMethod(method, "GET");
            String id = m.group(1);
            String sub = m.group(2) == null ? "" : m.group(2);
            switch (sub) {
                case "":
                    return cases.details(id);
                case "/hearing":
                    try {
                        return cases.hearing(id, demo(exchange), language(exchange));
                    } catch (IllegalArgumentException e) {
                        throw new BadRequestException(e.getMessage());
                    }
                case "/tipping-points":
                    return cases.tippingPoints(id);
                default:
                    break;
            }
        }
        if (path.equals("/api/user-hearing")) {
            requireMethod(method, "POST");
            JsonNode request = readBody(exchange);
            try {
                return cases.userHearing(request.path("facts").asText(""), strings(request.path("applicant")),
                        strings(request.path("government")), request.path("demo").asBoolean(false),
                        Language.fromCode(request.path("language").asText("")));
            } catch (IllegalArgumentException e) {
                throw new BadRequestException(e.getMessage());
            }
        }
        if (path.equals("/api/interactive")) {
            requireMethod(method, "POST");
            JsonNode request = readBody(exchange);
            try {
                return cases.openInteractive(request.path("facts").asText(""), text(request, "side"),
                        request.path("demo").asBoolean(false),
                        Language.fromCode(request.path("language").asText("")));
            } catch (IllegalArgumentException e) {
                throw new BadRequestException(e.getMessage());
            }
        }
        Matcher live = LIVE_PATH.matcher(path);
        if (live.matches()) {
            requireMethod(method, "POST");
            try {
                return live.group(2).equals("close") ? cases.closeInteractive(live.group(1))
                        : cases.argueInteractive(live.group(1), text(readBody(exchange), "text"));
            } catch (IllegalArgumentException e) {
                throw new BadRequestException(e.getMessage());
            }
        }
        if (path.equals("/api/simulations")) {
            requireMethod(method, "POST");
            JsonNode request = readBody(exchange);
            int rounds = request.path("rounds").asInt(TrialSimulation.DEFAULT_ROUNDS);
            if (rounds < 1 || rounds > TrialSimulation.MAX_ROUNDS) {
                throw new BadRequestException("rounds must be between 1 and " + TrialSimulation.MAX_ROUNDS);
            }
            return cases.simulate(text(request, "caseId"), rounds, request.path("fresh").asBoolean(false),
                    request.path("demo").asBoolean(false));
        }
        if (path.equals("/api/strategy")) {
            requireMethod(method, "POST");
            JsonNode request = readBody(exchange);
            return cases.counterArguments(text(request, "caseId"), text(request, "text"));
        }
        throw new CaseService.NotFoundException("No such endpoint: " + method + " " + path);
    }

    /** ?language=he בכתובת. בלי הפרמטר: אנגלית. */
    private static Language language(HttpExchange exchange) {
        String query = exchange.getRequestURI().getQuery();
        for (String part : query == null ? new String[0] : query.split("&")) {
            if (part.startsWith("language=")) {
                return Language.fromCode(part.substring("language=".length()));
            }
        }
        return Language.ENGLISH;
    }

    /** ?demo=true בכתובת. */
    private static boolean demo(HttpExchange exchange) {
        String query = exchange.getRequestURI().getQuery();
        return query != null && java.util.Arrays.asList(query.split("&")).contains("demo=true");
    }

    private static void requireMethod(String method, String expected) {
        if (!method.equals(expected)) {
            throw new BadRequestException("Expected " + expected + ", got " + method);
        }
    }

    private static JsonNode readBody(HttpExchange exchange) {
        try {
            return JSON.readTree(exchange.getRequestBody());
        } catch (IOException e) {
            throw new BadRequestException("The request body is not valid JSON");
        }
    }

    private static java.util.List<String> strings(JsonNode array) {
        java.util.List<String> result = new java.util.ArrayList<>();
        array.forEach(item -> result.add(item.asText("")));
        return result;
    }

    private static String text(JsonNode request, String field) {
        String value = request.path(field).asText("");
        if (value.isBlank()) {
            throw new BadRequestException("Missing field: " + field);
        }
        return value;
    }

    private static Map<String, String> error(String code, String message) {
        return Map.of("error", code, "message", message);
    }

    private static void send(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static class BadRequestException extends RuntimeException {
        BadRequestException(String message) {
            super(message);
        }
    }
}

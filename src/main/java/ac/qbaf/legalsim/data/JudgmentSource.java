package ac.qbaf.legalsim.data;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * מוריד את הטקסט המלא של פסק דין.
 * <p>
 * קודם מ-HUDOC: דף התיק עצמו (hudoc.echr.coe.int/eng#...) הוא אפליקציית JavaScript ריקה, אבל שירות ההמרה
 * שהדף משתמש בו מחזיר את גוף פסק הדין כ-HTML. אם הוא נכשל — מאתר המראה ferenda.lagen.nu.
 */
public class JudgmentSource {
    private static final String HUDOC_URL =
            "https://hudoc.echr.coe.int/app/conversion/docx/html/body?library=ECHR&id=";
    private static final String MIRROR_URL = "https://ferenda.lagen.nu/dom/echr/";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public String fetchText(String caseId) throws IOException, InterruptedException {
        try {
            return htmlToText(get(HUDOC_URL + caseId, caseId));
        } catch (IOException hudocFailed) {
            try {
                return htmlToText(get(MIRROR_URL + caseId, caseId));
            } catch (IOException mirrorFailed) {
                mirrorFailed.addSuppressed(hudocFailed);
                throw new IOException("Could not download " + caseId + " from HUDOC (" + hudocFailed.getMessage()
                        + ") or from the mirror (" + mirrorFailed.getMessage() + ")", mirrorFailed);
            }
        }
    }

    private String get(String url, String caseId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        // מזהה לא קיים מחזיר דף קצר או ריק
        if (response.statusCode() != 200 || response.body().length() < 2000) {
            throw new IOException("HTTP " + response.statusCode() + " for " + caseId);
        }
        return response.body();
    }

    /** ממיר HTML לטקסט, שורה לכל פסקה או כותרת. */
    static String htmlToText(String html) {
        Document doc = Jsoup.parse(html);
        doc.select("script, style, nav, header, footer").remove();
        doc.select("br").append("\\n");
        doc.select("p, h1, h2, h3, h4, h5, h6, li, div").prepend("\\n");
        return doc.body().text()
                .replace("\\n", "\n")
                .replaceAll("[ \\t]*\n[ \\t]*", "\n")
                .replaceAll("\n{2,}", "\n")
                .strip();
    }
}

package ac.qbaf.legalsim;

import ac.qbaf.legalsim.llm.Llm;
import ac.qbaf.legalsim.llm.ModelStoppedException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * ריצה על הרבה תיקים: מחכה ל-VPN, ממשיכה הלאה כשתיק אחד נכשל, ועוצרת כשהמודל מפסיק לעבוד.
 * LEGALSIM_PARALLEL: כמה תיקים במקביל (ברירת מחדל 1).
 * קוד יציאה: 0 הכול הסתיים, 1 יש תיקים שנכשלו (הרצה נוספת תנסה רק אותם), 3 המודל הופסק לריצה הזאת.
 */
final class LongRun {
    static final int MODEL_STOPPED = 3;

    interface Task {
        void run(String id) throws IOException;
    }

    static int run(String name, List<String> ids, Path results, Task task) throws IOException {
        Llm.longRun();
        int parallel = Integer.parseInt(System.getenv().getOrDefault("LEGALSIM_PARALLEL", "1"));
        List<String> failed = Collections.synchronizedList(new ArrayList<>());
        String[] stopped = new String[1];
        long start = System.nanoTime();
        ExecutorService pool = Executors.newFixedThreadPool(parallel);
        for (String id : ids) {
            pool.execute(() -> {
                if (stopped[0] != null) {
                    return;
                }
                long began = System.nanoTime();
                try {
                    task.run(id);
                    System.out.printf("%s  took %.0fs%n", id, (System.nanoTime() - began) / 1e9);
                } catch (ModelStoppedException e) {
                    stopped[0] = e.getMessage();
                } catch (Exception e) {
                    failed.add(id);
                    System.out.println(id + "  FAILED: " + e.getMessage());
                }
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(30, TimeUnit.DAYS);
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
        }
        String summary = "%s  %s  %d cases, %d failed %s, %.0fs  (%s)".formatted(LocalDateTime.now().withNano(0),
                name, ids.size(), failed.size(), failed, (System.nanoTime() - start) / 1e9, Llm.usage())
                + (stopped[0] == null ? "" : "\n  MODEL STOPPED: " + stopped[0]
                + ". Finished cases are saved; the next run may use it again.");
        System.out.println(summary);
        Llm.release();
        Files.createDirectories(results);
        Files.writeString(results.resolve("runs.log"), summary + "\n", StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
        return stopped[0] != null ? MODEL_STOPPED : failed.isEmpty() ? 0 : 1;
    }

    private LongRun() {
    }
}

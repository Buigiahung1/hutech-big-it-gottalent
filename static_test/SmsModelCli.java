import com.uth.smsguard.platform.inbox.SmsResearchModel;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class SmsModelCli {
    public static void main(String[] args) throws Exception {
        SmsResearchModel model = new SmsResearchModel(new FileInputStream(args[0]));
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        java.util.List<Long> timings = new java.util.ArrayList<>();
        for (String line; (line = reader.readLine()) != null;) {
            String text = new String(Base64.getDecoder().decode(line), StandardCharsets.UTF_8);
            long start = System.nanoTime();
            double score = model.score(text);
            timings.add(System.nanoTime() - start);
            System.out.printf(java.util.Locale.ROOT, "%.15f%n", score);
        }
        if (!timings.isEmpty()) {
            java.util.Collections.sort(timings);
            int idx = (int)Math.ceil(timings.size() * .95) - 1;
            System.err.println("host JVM score only p95_ms=" + timings.get(idx) / 1e6);
        }
    }
}

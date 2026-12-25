import java.io.BufferedReader;
import java.io.FileReader;

// One fresh ART process per measurement. No network, model, or microphone.
public final class Load {
    private static int pss() throws Exception {
        int sum = 0;
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/smaps"))) {
            String line;
            while ((line=reader.readLine())!=null) {
                if (line.startsWith("Pss:")) sum += Integer.parseInt(line.substring(4).trim().split(" ")[0]);
            }
        }
        if (sum == 0) throw new IllegalStateException("smaps unavailable");
        return sum;
    }
    public static void main(String[] args) throws Exception {
        int before = pss();
        long start = System.nanoTime();
        Class.forName(args[0]).getMethod("touch").invoke(null);
        long elapsed = (System.nanoTime() - start) / 1000000;
        Thread.sleep(300);
        int after = pss();
        System.out.println(args[0] + " load_ms=" + elapsed + " pss_before_kib=" + before +
                " pss_after_kib=" + after + " delta_kib=" + (after-before));
    }
}

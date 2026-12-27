import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import jdk.jfr.consumer.RecordingFile;
import jdk.jfr.consumer.RecordedFrame;

/** java scripts/performance/JdbcProfile.java worker.jfr */
class JdbcProfile {
    static class Sample {
        long count, nanos;
        void add(long duration) { count++; nanos += duration; }
    }

    public static void main(String[] args) throws Exception {
        var calls = new HashMap<String, Sample>();
        var total = new Sample();
        try (var recording = new RecordingFile(Path.of(args[0]))) {
            while (recording.hasMoreEvents()) {
                var event = recording.readEvent();
                if (!event.getEventType().getName().equals("jdk.SocketRead") || event.getStackTrace() == null) continue;
                boolean jdbc = false;
                var seen = new java.util.HashSet<String>();
                long duration = event.getDuration().toNanos();
                for (RecordedFrame frame : event.getStackTrace().getFrames()) {
                    var method = frame.getMethod();
                    String type = method.getType().getName();
                    if (!jdbc && type.startsWith("org.postgresql.")) {
                        total.add(duration);
                        jdbc = true;
                    }
                    if (jdbc && type.startsWith("net.ximatai.muyun.spring.") && !type.contains("$$")) {
                        String key = type.substring(type.lastIndexOf('.') + 1) + "." + method.getName() + ":" + frame.getLineNumber();
                        if (seen.add(key)) calls.computeIfAbsent(key, ignored -> new Sample()).add(duration);
                    }
                }
            }
        }
        System.out.printf("%d PostgreSQL socket reads, %.3fs (summed across threads)%n", total.count, total.nanos / 1e9);
        System.out.println("Inclusive frames (overlap), reads and seconds:");
        calls.entrySet().stream().sorted(Map.Entry.<String, Sample>comparingByValue(
                java.util.Comparator.comparingLong(sample -> sample.nanos)).reversed()).limit(30)
                .forEach(entry -> System.out.printf("%8d %8.3f %s%n", entry.getValue().count,
                        entry.getValue().nanos / 1e9, entry.getKey()));
    }
}

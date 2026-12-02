import com.singalong.core.MidiParser;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.io.*;
import java.security.*;

/** Audit every MIDI with the app's compiled shared parser without retaining song bodies. */
public final class CatalogMidiAudit {
    static String quote(String value) { return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\""; }
    static void writeText(DataOutputStream output, String value) throws IOException {
        byte[] bytes = Objects.toString(value, "").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        output.writeInt(bytes.length); output.write(bytes);
    }
    public static void main(String[] args) throws Exception {
        int total = 0, passed = 0, withLyrics = 0, maxEvents = 0;
        var errors = new TreeMap<String, Integer>();
        var samples = new ArrayList<String>();
        var warningCounts = new TreeMap<String, Integer>();
        var warningSamples = new ArrayList<String>();
        var fingerprints = new TreeMap<String, String>();
        long started = System.nanoTime();
        try (var zip = new ZipFile(args[0])) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                total++;
                try (var input = zip.getInputStream(entry)) {
                    var sequence = MidiParser.INSTANCE.parse(input.readNBytes(MidiParser.MAX_FILE_BYTES + 1));
                    passed++;
                    if (!sequence.getLyrics().getLines().isEmpty()) withLyrics++;
                    maxEvents = Math.max(maxEvents, sequence.getEvents().size());
                    // Reflection keeps the audit runnable against the previous release's parser jar.
                    Collection<?> warnings;
                    try { warnings = (Collection<?>) sequence.getClass().getMethod("getWarnings").invoke(sequence); }
                    catch (NoSuchMethodException oldVersion) { warnings = List.of(); }
                    for (var warning : warnings) warningCounts.merge(warning.toString(), 1, Integer::sum);
                    if (!warnings.isEmpty() && warningSamples.size() < 20) warningSamples.add(
                        "{\"entry\":" + quote(entry.getName()) + ",\"warnings\":" + quote(warnings.toString()) +
                        ",\"events\":" + sequence.getEvents().size() + ",\"durationUs\":" + sequence.getDurationUs() +
                        ",\"lyricLines\":" + sequence.getLyrics().getLines().size() + "}");
                    if (args.length > 2) {
                        var digest = MessageDigest.getInstance("SHA-256");
                        try (var output = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
                            output.writeLong(sequence.getDurationUs());
                            writeText(output, sequence.getTitle());
                            writeText(output, sequence.getLyricEncoding());
                            output.writeInt(sequence.getEvents().size());
                            for (var event : sequence.getEvents()) { output.writeLong(event.getTimeUs()); output.writeInt(event.getMessage()); }
                            writeText(output, sequence.getLyrics().getTitle());
                            writeText(output, sequence.getLyrics().getArtist());
                            output.writeInt(sequence.getLyrics().getLines().size());
                            for (var line : sequence.getLyrics().getLines()) {
                                output.writeLong(line.getStartMs()); writeText(output, line.getText()); output.writeInt(line.getSpans().size());
                                for (var span : line.getSpans()) { output.writeLong(span.getStartMs()); writeText(output, span.getText()); }
                            }
                        }
                        fingerprints.put(entry.getName(), HexFormat.of().formatHex(digest.digest()));
                    }
                } catch (Exception error) {
                    String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
                    errors.merge(message, 1, Integer::sum);
                    if (samples.size() < 20) samples.add("{\"entry\":" + quote(entry.getName()) + ",\"error\":" + quote(message) + "}");
                }
                if (total % 1000 == 0) System.out.println("Audited " + total + "; passed " + passed);
            }
        }
        var errorFields = new ArrayList<String>();
        errors.forEach((message, count) -> errorFields.add(quote(message) + ":" + count));
        var warningFields = new ArrayList<String>();
        warningCounts.forEach((message, count) -> warningFields.add(quote(message) + ":" + count));
        String result = "{\"total\":" + total + ",\"passed\":" + passed + ",\"withLyrics\":" + withLyrics +
            ",\"maxEventCount\":" + maxEvents + ",\"seconds\":" + ((System.nanoTime() - started) / 1e9) +
            ",\"errors\":{" + String.join(",", errorFields) + "},\"samples\":[" + String.join(",", samples) +
            "],\"warningCounts\":{" + String.join(",", warningFields) + "},\"warningSamples\":[" + String.join(",", warningSamples) + "]}";
        Files.writeString(Path.of(args[1]), result);
        if (args.length > 2) {
            var fields = new ArrayList<String>();
            fingerprints.forEach((name, hash) -> fields.add(quote(name) + ":" + quote(hash)));
            Files.writeString(Path.of(args[2]), "{" + String.join(",", fields) + "}");
        }
        System.out.println(result);
        if (passed != total) System.exit(1);
    }
}

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Prepares the versioned runtime's symbol archive without altering the source JDK. */
class StoreCtSym {
    public static void main(String[] args) throws IOException, InterruptedException {
        switch (args[0]) {
            case "prepare" -> prepare(Path.of(args[1]), Path.of(args[2]));
            case "verify" -> verify(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
            default -> throw new IllegalArgumentException("Unknown command: " + args[0]);
        }
    }

    private static void prepare(Path source, Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        try (ZipFile input = new ZipFile(source.toFile());
             ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(destination))) {
            for (var entries = input.entries(); entries.hasMoreElements();) {
                ZipEntry original = entries.nextElement();
                ZipEntry stored = new ZipEntry(original);
                stored.setMethod(ZipEntry.STORED);
                stored.setCompressedSize(stored.getSize());
                output.putNextEntry(stored);
                try (var data = input.getInputStream(original)) {
                    data.transferTo(output);
                }
                output.closeEntry();
            }
            if (input.getComment() != null) {
                output.setComment(input.getComment());
            }
        }

        // Check the entries, not merely the new archive's CRCs.
        try (ZipFile input = new ZipFile(source.toFile());
             ZipFile output = new ZipFile(destination.toFile())) {
            if (input.size() != output.size()) {
                throw new IOException("ct.sym entry count changed");
            }
            for (var entries = input.entries(); entries.hasMoreElements();) {
                ZipEntry original = entries.nextElement();
                ZipEntry stored = output.getEntry(original.getName());
                if (stored == null || stored.getMethod() != ZipEntry.STORED
                        || original.getSize() != stored.getSize()
                        || original.getCrc() != stored.getCrc()) {
                    throw new IOException("ct.sym entry changed: " + original.getName());
                }
                try (var before = input.getInputStream(original);
                     var after = output.getInputStream(stored)) {
                    if (!Arrays.equals(before.readAllBytes(), after.readAllBytes())) {
                        throw new IOException("ct.sym data changed: " + original.getName());
                    }
                }
            }
        }
        System.out.printf("ct.sym: %d -> %d installed bytes (outer ZIP compresses these)%n",
                Files.size(source), Files.size(destination));
    }

    private static void verify(Path prepared, Path archive, Path image)
            throws IOException, InterruptedException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry entry = zip.getEntry("lib/ct.sym");
            if (entry == null) {
                throw new IOException("Missing lib/ct.sym in " + archive);
            }
            try (var data = zip.getInputStream(entry)) {
                if (!Arrays.equals(Files.readAllBytes(prepared), data.readAllBytes())) {
                    throw new IOException("Packaged ct.sym does not match the prepared archive");
                }
            }
            System.out.printf("Runtime ZIP: %d bytes; compressed ct.sym: %d bytes%n",
                    Files.size(archive), entry.getCompressedSize());
        }
        if (Files.mismatch(prepared, image.resolve("lib/ct.sym")) != -1) {
            throw new IOException("Runtime image does not contain the prepared ct.sym");
        }

        // Compile with the build JDK, then exercise the packaged runtime without javac.
        Path work = Files.createTempDirectory(image.getParent(), "ct-sym-test-");
        Path source = work.resolve("SymbolTest.java");
        Path compiled = work.resolve("SymbolTest.class");
        Files.writeString(source, """
                public class SymbolTest {
                    public static void main(String[] args) throws Exception {
                        // JD-Core uses this archive for release-aware API lookup.
                        java.io.File symbols = new java.io.File(System.getProperty("java.home"), "lib/ct.sym");
                        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(symbols)) {
                            java.util.zip.ZipEntry object = zip.stream()
                                    .filter(entry -> entry.getName().endsWith("/java.base/java/lang/Object.sig")
                                            && entry.getName().split("/", 2)[0].contains("8"))
                                    .findFirst().orElseThrow(() -> new java.io.IOException("Java 8 Object signature missing"));
                            try (java.io.DataInputStream data = new java.io.DataInputStream(zip.getInputStream(object))) {
                                if (data.readInt() != 0xCAFEBABE) {
                                    throw new java.io.IOException("Invalid ct.sym class signature");
                                }
                            }
                        }
                        System.out.println(java.util.Optional.of("ct.sym OK").get());
                        // Eclipse ECJ still uses the standard compiler APIs.
                        Class.forName("javax.lang.model.SourceVersion");
                        Class.forName("javax.tools.JavaCompiler");
                        try {
                            Class.forName("com.sun.tools.javac.Main");
                            throw new AssertionError("jdk.compiler must not be bundled");
                        } catch (ClassNotFoundException expected) {
                            System.out.println("Compiler API present; javac absent");
                        }
                        // SpotBugs needs these types at runtime; checking class loading keeps
                        // the smoke test independent of external Maven dependencies.
                        Class.forName("java.sql.Statement");
                        Class.forName("java.rmi.Remote");
                        Class.forName("java.lang.management.ManagementFactory");
                        Class.forName("javax.script.ScriptEngine");
                        Class.forName("com.sun.management.OperatingSystemMXBean");
                        System.out.println("SpotBugs runtime modules OK");
                    }
                }
                """);
        String suffix = System.getProperty("os.name").startsWith("Windows") ? ".exe" : "";
        try {
            if (Files.exists(image.resolve("bin/javac" + suffix))) {
                throw new IOException("Unexpected javac executable in runtime image");
            }
            Path javac = Path.of(System.getProperty("java.home"), "bin", "javac" + suffix);
            run(javac, "--release", "8", "-d", work.toString(), source.toString());
            run(image.resolve("bin/java" + suffix), "-cp", work.toString(), "SymbolTest");
        } finally {
            Files.deleteIfExists(compiled);
            Files.deleteIfExists(source);
            Files.deleteIfExists(work);
        }
    }

    private static void run(Path executable, String... arguments) throws IOException, InterruptedException {
        var command = new java.util.ArrayList<String>();
        command.add(executable.toAbsolutePath().toString());
        command.addAll(Arrays.asList(arguments));
        if (new ProcessBuilder(command).inheritIO().start().waitFor() != 0) {
            throw new IOException("Runtime smoke test failed: " + executable);
        }
    }
}

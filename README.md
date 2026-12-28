# jre-builder
A tool to create JRE from JDK


## Build

Run `mvn clean package` with a Java 25 JDK to generate the runtime ZIP.

Starting with 5.3.0, runtime image resources are not compressed internally, and
`lib/ct.sym` is stored without per-entry compression. The outer distribution ZIP
provides compression for both. The build preserves every symbol entry and leaves
the source JDK untouched. The resulting installed runtime is larger, but the
download is smaller. No previously published runtime ZIP is replaced.

Starting with 5.3.2, the runtime omits `jdk.compiler` (javac), which was needed
by the former NetBeans diff component in JD-GUI-DUO. It retains `java.compiler`
for Eclipse ECJ and `lib/ct.sym` for the decompilers' release-aware API lookup.
The package phase compiles a Java 8 fixture with the build JDK, then runs it
with the generated runtime to check the packaged symbol archive, compiler APIs
and JDK classes required by JD-GUI-DUO's SpotBugs integration, and the absence
of javac.
Pull requests changing the build run this check on all five target platforms;
release publication still requires a tag push.

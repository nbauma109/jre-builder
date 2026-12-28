# jre-builder
A tool to create JRE from JDK


## Build

Run `mvn clean package` with a Java 25 JDK to generate the runtime ZIP.

Starting with 5.3.0, runtime image resources are not compressed internally, and
`lib/ct.sym` is stored without per-entry compression. The outer distribution ZIP
provides compression for both. The build preserves every symbol entry and leaves
the source JDK untouched. The resulting installed runtime is larger, but the
download is smaller. No previously published runtime ZIP is replaced.

The package phase checks the packaged symbol archive and runs the generated
runtime's compiler with `--release 8` followed by execution of the compiled class.
Starting with 5.3.1, the smoke test also loads the JDK classes required by
JD-GUI-DUO's SpotBugs integration.
Pull requests changing the build run this check on all five target platforms;
release publication still requires a tag push.

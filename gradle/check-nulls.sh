#!/usr/bin/env bash
set -euo pipefail
export JAVA_HOME="${JAVA_HOME:-$PWD/.gradle/jdk17}"
mkdir -p build
cat > build/nullcheck.gradle <<'EOF'
allprojects {
    tasks.register('nullCheckClasspath') {
        doLast {
            def cp = sourceSets.test.compileClasspath + sourceSets.main.compileClasspath
            project.file('build/nullcheck.cp').text = cp.filter { it.exists() }.asPath
        }
    }
}
EOF
./gradlew --offline -I build/nullcheck.gradle nullCheckClasspath
ext=${JAVA_EXTENSION_DIR:-$(ls -d ~/.vscode/extensions/redhat.java-*-linux-x64 | sort -V | tail -1)}
"$ext"/jre/*/bin/java -jar "$ext"/server/plugins/org.eclipse.jdt.core.compiler.batch_*.jar \
    -17 --system "$JAVA_HOME" -proc:none -d none -classpath "$(cat build/nullcheck.cp)" \
    -annotationpath "$PWD/gradle/eclipse-annotations" -properties gradle/eclipse-null-analysis.prefs \
    '-warn:+nullAnnot(javax.annotation.Nullable|javax.annotation.Nonnull|javax.annotation.ParametersAreNonnullByDefault),null' \
    src/main/java src/test/java > build/nullcheck.log 2>&1 || { cat build/nullcheck.log; exit 1; }
if grep -B3 -E '^(Null type safety|Potential null pointer access|Null pointer access|Null type mismatch)' build/nullcheck.log; then
    exit 1
fi
echo "No null conversion or access warnings. Full compiler output in build/nullcheck.log."

#!/bin/bash
# Mock eSCL tests on the JVM (no Android runtime, no real scanner).
set -e
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/jdk-17.0.21.1+2}"
export PATH="$JAVA_HOME/bin:$PATH"
KOTLINC="${KOTLINC:-$HOME/workspace/tools/kotlinc/bin/kotlinc}"
OUT="${TEST_OUT:-$(mktemp -d)}"; mkdir -p "$OUT"
javac -d "$OUT" tests/stubs/org/xmlpull/v1/XmlPullParser.java tests/stubs/android/util/Xml.java
"$KOTLINC" -classpath "$OUT:$HOME/workspace/tools/kotlinc/lib/kotlin-stdlib.jar" \
  -d "$OUT" app/src/main/kotlin/com/bishalaryal/xscanner/Escl.kt tests/MockEsclTest.kt
java -Dhttp.proxyHost= -Dhttps.proxyHost= -Dhttp.nonProxyHosts="127.0.0.1|localhost" -cp "$OUT:$HOME/workspace/tools/kotlinc/lib/kotlin-stdlib.jar" \
  com.bishalaryal.xscanner.MockEsclTest
"$KOTLINC" -classpath "$HOME/workspace/tools/kotlinc/lib/kotlin-stdlib.jar" \
  -d "$OUT" app/src/main/kotlin/com/bishalaryal/xscanner/DocProcess.kt \
  app/src/main/kotlin/com/bishalaryal/xscanner/Docx.kt tests/DocProcessTest.kt
java -cp "$OUT:$HOME/workspace/tools/kotlinc/lib/kotlin-stdlib.jar" \
  com.bishalaryal.xscanner.DocProcessTest

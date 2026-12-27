#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${JSON_JAR:=$PWD/../sdk/json-20240303.jar}"
classes="$(mktemp -d)"
java com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options -encoding UTF-8 -cp "$JSON_JAR" -d "$classes" java/cn/qingbridge/local/{Login,Wire}.java test/LocalTest.java
java -cp "$classes:$JSON_JAR" cn.qingbridge.local.LocalTest

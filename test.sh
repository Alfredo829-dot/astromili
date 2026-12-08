#!/bin/bash
set -e
cd "$(dirname "$0")"
export JAVA_HOME=/workspace/panel-cel/toolchain/jdk-17.0.20.1+1; export PATH=$JAVA_HOME/bin:$PATH
rm -rf /tmp/astro-test && mkdir -p /tmp/astro-test
javac -encoding UTF-8 -d /tmp/astro-test src/com/alfredo/astromili/core/*.java test/CoreTests.java
java -cp /tmp/astro-test CoreTests

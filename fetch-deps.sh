#!/bin/bash
# Descarga TensorFlow Lite (Apache 2.0) y el modelo ESRGAN 4x (Apache 2.0, TensorFlow examples).
set -e; cd "$(dirname "$0")"; mkdir -p third_party assets; cd third_party
for a in tensorflow-lite tensorflow-lite-api; do curl -sSL -o $a.aar https://repo1.maven.org/maven2/org/tensorflow/$a/2.16.1/$a-2.16.1.aar; done
mkdir -p tfl tfapi; (cd tfl && unzip -qo ../tensorflow-lite.aar); (cd tfapi && unzip -qo ../tensorflow-lite-api.aar)
[ -f ../assets/esrgan.tflite ] || curl -sSL -o ../assets/esrgan.tflite https://storage.googleapis.com/download.tensorflow.org/models/tflite/esrgan/ESRGAN.tflite

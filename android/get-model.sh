#!/usr/bin/env bash
# Downloads the object detector (EfficientDet-Lite2, COCO, Apache 2.0) once, at build time.
# The app itself never goes online.
set -euo pipefail
cd "$(dirname "$0")/app/src"
sum="6fd32c84ab1eb0f7e7f3a7a20a20d7df1530daa8378728f7c79571096286bd52"
mkdir -p main/assets debug/assets
if [ ! -f main/assets/objects.tflite ]; then
  curl -fsSL -o main/assets/objects.tflite \
    https://storage.googleapis.com/download.tensorflow.org/models/tflite/task_library/object_detection/android/lite-model_efficientdet_lite2_detection_metadata_1.tflite
fi
sha256sum main/assets/objects.tflite
if [ -n "$sum" ]; then echo "$sum  main/assets/objects.tflite" | sha256sum -c; fi
[ -f debug/assets/probe.jpg ] || curl -fsSL -o debug/assets/probe.jpg https://storage.googleapis.com/mediapipe-assets/cats_and_dogs.jpg

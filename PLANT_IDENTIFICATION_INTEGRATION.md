# Leaf Disease Detection Integration

The offline leaf scan uses **one model**, `app/src/main/assets/model_int8.tflite`,
with the 22 labels in `class_mapping.json`. The separate online PlantNet feature
and its account/quota flow remain independent.

## Scan flow

1. Decode the camera photo or gallery image and apply EXIF orientation.
2. Center-crop, resize to 224 x 224 RGB, and normalize pixels to [-1, 1].
3. Run the disease model across all 22 disease/healthy classes.
4. Apply the raw confidence and top-two margin checks.
5. For an accepted result, derive the crop from the disease class and retain the
   original label for disease information, healthy-leaf handling, and treatment plans.
6. For a rejected result, show a retry message without a confirmed crop or treatment prediction.

There is no preliminary plant model, plant-confidence gate, or crop-specific score
filtering/renormalization.

## Ownership and configuration

- `InferencePipeline.getInstance(context)` owns a shared `LeafClassifier` and
  serializes scans. Both detection screens use it.
- `DiseaseDetectionViewModel` runs decoding/inference off the main thread,
  cancels obsolete scans, and recycles its decoded bitmap. Closing this screen
  does not close the shared model used by the main camera.
- `ModelLoader` creates an interpreter owned by its classifier.
- `ModelConfig` defines the model file, label file, input dimensions, and class count.
- `AIConfig` retains the baseline disease confidence threshold of 0.35 and
  margin threshold of 0.05. These need calibration against held-out labeled photos;
  model scores do not establish real-world accuracy.

## Crop mapping

| Disease class index | Crop |
| --- | --- |
| 0-5 | Chili |
| 6-11 | Eggplant |
| 12-21 | Tomato |

Healthy classes remain 3 (Chili), 7 (Eggplant), and 21 (Tomato).
`PlantType.fromDiseaseClassIndex` uses these disease indices.
Accepted results expose one disease confidence; there is no separate plant-confidence score.

## Validation

Run:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

`SingleModelInferenceTest` covers all labels, crop mapping, treatment lookup,
raw confidence preservation, cross-crop ambiguity, threshold boundaries, and
invalid outputs. `SingleModelPipelineInstrumentedTest` checks actual Android
inference and camera/file/gallery parity on a connected device.

The synthetic-image checks verify integration, not prediction accuracy.
Validate accuracy and rejection behavior using unseen leaf photos, other crops,
and non-leaf images before choosing new confidence thresholds.

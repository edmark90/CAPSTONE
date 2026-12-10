# Leaf Disease Detection Integration

The offline leaf scan uses **one model**, `app/src/main/assets/model_int8.tflite`
(a historical filename), with the 22 labels in `class_mapping.json`. The separate
online PlantNet feature and its account/quota flow remain independent.

Current bundle: **EfficientNetV2B0**, selected export **float16 weights with
float32 input/output**, 1 x 224 x 224 x 3 RGB, 22-class softmax. Model format is
declared in `model_contract.json`, never inferred from the file name.

Source export: `spc_efficientnetv2b0_outputs_20261208_011342_530315`, model SHA-256
`477ea24e3b5060d8a043275f6e9121dfbb0f9d9e03df9930aa41909c3669aaa1`.
The deployed bundle and all 22 notebook parity fixtures match these source files
byte for byte. The notebook reports 90.82% Keras internal test accuracy; the selected
FP16 TFLite reports 90.86% on 2,757 internal test images. These measurements do not
establish accuracy on independent mobile camera photos.

## Scan flow

1. Decode the camera photo or gallery image to upright sRGB and apply EXIF orientation.
2. **Full image** (no crop, no mask, no sharpening): the longest edge is limited to
   1600 px, then resized to 224 x 224 with TensorFlow half-pixel bilinear
   (`antialias=False`) and scaled to RGB **[0, 1]**.
3. Run the disease model across all 22 disease/healthy classes.
4. Apply the exported confidence and top-two margin checks.
5. For an accepted result, derive the crop from the disease class and retain the
   original label for disease information, healthy-leaf handling, and treatment plans.
6. For a rejected result, show a retry message without a confirmed crop or treatment prediction.
7. When estimates are enabled and the export has no calibrated acceptance, the app's
   score/margin cutoffs decide whether a result is available. The result screen shows
   the predicted condition and original model output under **Confidence**, without a
   provisional-estimate banner. Users can save the result and open its care guide.
   Saving a scan does not change its model score or calibration status.

The 224 x 224 float resize matches the notebook's reference inputs. For photos above
1600 px, Android uses a bounded native decode; its pixels can differ from Pillow's
bilinear thumbnail even though geometry matches. On the legacy decoder, sample at
or above the target resolution before reducing, so detail is not discarded and then
upscaled. Returned bitmaps remain at most 1600 px; legacy decode can temporarily use
an image with an edge below 3200 px. Hardware bitmaps are copied to software before
the quality check, with caller ownership preserved.

There is no preliminary plant model, plant-confidence gate, or crop-specific score
filtering/renormalization.

### Normalization

The app performs **no [-1, 1] mapping**. It supplies RGB [0, 1], matching
`load_and_preprocess()` in the notebook (`tf.image.resize(...) / 255.0`). The exported
graph applies `Rescaling(255)` plus EfficientNetV2B0's built-in preprocessing, so
scaling happens exactly once, inside the model. `ModelContract` refuses to load a
bundle whose declared `external_float_range`, `resize`, `color_format` or tensor
declarations differ from what `ImageProcessor` implements.

## Ownership and configuration

- `InferencePipeline.getInstance(context)` owns a shared `LeafClassifier` and
  serializes scans. Both detection screens use it.
- `DiseaseDetectionViewModel` runs decoding/inference off the main thread,
  cancels obsolete scans, and recycles its decoded bitmap.
- `ModelLoader` maps the asset and creates an interpreter owned by its classifier.
- `ModelConfig` defines the model file, label file, input dimensions, and class count.
- `ModelContract` is the single source of truth for tensor types/quantization,
  external pixel range, resize/color declarations, label order, thresholds, softmax
  sum tolerance, architecture and the SHA-256 binding between weights and metadata.
- `AIConfig` constants are only a fallback for pure score evaluation; runtime
  classification uses the contract's thresholds.

## Rejection behavior

This export was produced without independent camera validation, so its
`rejection_calibration.json` / `model_contract.json` contain sentinel thresholds
(1.1) and `acceptance_enabled: false`. The app reports the raw top-1 score but does
**not** promote it to a confirmed diagnosis, and it never renormalizes or inflates
scores. The exported sentinels and acceptance flag are preserved.

`ProvisionalMode` separately controls unvalidated suggestions in Settings. Defaults
are enabled, score >= 0.60 and top-two margin >= 0.15. These cutoffs are not calibrated
accuracy or unknown-image rejection guarantees. Passing them yields
`ClassificationResult.Provisional`, `hasPrediction=true`, `isSuccess=false`; disabling
them yields `Rejected(UncalibratedModel)`. A future calibrated export always uses
its own thresholds without falling back to provisional estimates. Settings changes
apply on the next scan without reloading weights.

Both result screens allow saving predictions through
`TreatmentPlanRepository.saveScanResult`. The photo and record are written before
the main screen navigates to the care guide. Save buttons show progress and prevent
repeated taps while saving; failures leave the result visible with a retry message.

## Crop mapping

| Disease class index | Crop |
| --- | --- |
| 0-5 | Chili |
| 6-11 | Eggplant |
| 12-21 | Tomato |

Healthy classes remain 3 (Chili), 7 (Eggplant), and 21 (Tomato).
`PlantType.fromDiseaseClassIndex` uses these disease indices.

## Validation

Validate a future export before installing it (including preprocessing, live tensor
types/quantization, model hash, label order and all 22 TFLite score vectors):

```powershell
python tools/ml/deploy_bundle.py '<output>/android_bundle' --parity '<output>/parity' --check-only --report tools/ml/verification/pipeline_notebook_bundle.json
```

Omit `--check-only` to deploy after validation; the installer backs up the existing
bundle and fixtures. The installer accepts this notebook's EfficientNetV2B0 internal
normalization rather than the previous model's `2*x-1` declaration.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=com.example.smartplantcare.ModelParityInstrumentedTest,com.example.smartplantcare.SingleModelPipelineInstrumentedTest,com.example.smartplantcare.ModelDeploymentInstrumentedTest"
```

`SingleModelInferenceTest` covers all labels, crop mapping, treatment lookup,
raw confidence preservation, cross-crop ambiguity, threshold boundaries, and
invalid outputs. `BundledModelContractTest` checks the packaged weights against
the contract hash and the exported preprocessing/tensor declarations.
`ModelParityInstrumentedTest` replays all 22 notebook fixtures on a device and
compares every resized RGB value and class probability with Python TFLite/Keras.
`SingleModelPipelineInstrumentedTest` checks camera/file/gallery parity, all eight
EXIF orientations, hardware bitmap compatibility, legacy decode detail and concurrent
buffer reuse. `ModelDeploymentInstrumentedTest` checks both provisional settings and
uncalibrated rejection while restoring the device's original preferences.

The synthetic-image checks verify integration, not prediction accuracy.

December 8 verification: build succeeded, 100 unit tests passed, and 14 Android
emulator tests passed (one optional cached-upload test skipped). All 22 notebook
fixtures passed; maximum Android/Python score difference was 0.000000716.
Camera capture, a 108 MP gallery upload, corrupt-image recovery and EXIF orientation
checks passed. Four deliberately mismatched bundles were rejected by the installer.
Evidence and the APK hash are saved in
`tools/ml/verification/pipeline_verification_20261208.json`. No physical phone was
connected during this run.

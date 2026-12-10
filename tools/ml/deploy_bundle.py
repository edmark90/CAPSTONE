"""Validate and install a complete notebook android_bundle and matching parity fixtures."""
import argparse
import hashlib
import json
import shutil
from datetime import datetime
from pathlib import Path
import numpy as np
import tensorflow as tf
from PIL import Image


def validate_bundle(bundle, parity, current_labels):
    """Read-only validation, including notebook inputs and exported score vectors."""
    contract = json.loads((bundle / 'model_contract.json').read_text())
    labels = json.loads((bundle / 'class_mapping.json').read_text())
    assert labels == current_labels, 'Supported disease/care-guide keys or ordering changed'
    assert set(labels) == {str(i) for i in range(22)}
    assert contract['labels'] == [labels[str(i)] for i in range(22)]
    assert contract['schema_version'] == 1 and contract['input_shape'] == [1, 224, 224, 3]
    # Normalization lives INSIDE the hash-bound graph; Android supplies RGB/255.
    assert contract['architecture'] == 'EfficientNetV2B0', 'Use this notebook architecture'
    assert contract['internal_normalization'] == '255*x_then_efficientnetv2b0_builtin'
    assert contract['external_float_range'] == [0, 1]
    assert contract['resize'] == 'bilinear_half_pixel_float' and contract['color_format'] == 'RGB'
    assert contract.get('decode_max_edge', 1600) == 1600
    assert type(contract['acceptance_enabled']) is bool
    assert contract['selected_format'] in ('float32', 'float16', 'int8')
    tolerance = float(contract['probability_sum_tolerance'])
    assert np.isfinite(tolerance) and 0 <= tolerance <= 1
    model = bundle / 'model_int8.tflite'
    digest = hashlib.sha256(model.read_bytes()).hexdigest()
    assert digest == contract['model_sha256'], 'Model/contract hash mismatch'
    manifest = json.loads((parity / 'manifest.json').read_text())
    assert manifest['model_sha256'] == digest and len(manifest['fixtures']) == 22
    interpreter = tf.lite.Interpreter(model_path=str(model), num_threads=4)
    interpreter.allocate_tensors()
    assert len(interpreter.get_input_details()) == len(interpreter.get_output_details()) == 1
    inp = interpreter.get_input_details()[0]
    out = interpreter.get_output_details()[0]
    for name, tensor, shape in [('input', inp, [1, 224, 224, 3]), ('output', out, [1, 22])]:
        declared = contract['tensor_specs'][name]
        dtype = np.dtype(tensor['dtype']).name
        assert tensor['shape'].tolist() == declared['shape'] == shape
        assert dtype == declared['dtype'] == contract[f'{name}_dtype']
        assert dtype in ('float32', 'uint8', 'int8')
        scale, zero = tensor['quantization']
        assert np.isclose(scale, declared['scale'], rtol=0, atol=1e-6)
        assert zero == declared['zero_point']
        assert dtype == 'float32' or np.isfinite(scale) and scale > 0
    for key in ['confidence_thresholds', 'margin_thresholds']:
        values = np.asarray(contract[key])
        assert values.shape == (22,) and np.isfinite(values).all() and np.all((values >= 0) & (values <= 1.1))
    assert {f['expected_class'] for f in manifest['fixtures']} == set(contract['labels'])
    input_atol = max(float(manifest['input_atol']), 1e-5)  # TF CPU/GPU float ordering
    output_atol = float(manifest['output_atol'])
    assert np.isfinite(input_atol) and 0 < input_atol <= 1e-5
    assert np.isfinite(output_atol) and 0 < output_atol <= (0.02 if contract['selected_format'] == 'int8' else 0.001)
    max_input_delta = max_output_delta = max_keras_export_delta = 0.0
    for fixture in manifest['fixtures']:
        for key in ['image', 'input']:
            path = (parity / fixture[key]).resolve()
            assert path.is_relative_to(parity.resolve()) and path.is_file()
        x = np.fromfile(parity / fixture['input'], dtype='<f4').reshape(1, 224, 224, 3)
        assert np.isfinite(x).all() and np.all((x >= 0) & (x <= 1))
        with Image.open(parity / fixture['image']) as image:
            # Notebook fixtures are already upright, lossless RGB PNGs.
            assert image.mode == 'RGB' and max(image.size) <= 1600
            rgb = np.asarray(image, dtype=np.float32)
        resized = tf.image.resize(rgb, [224, 224], method='bilinear', antialias=False).numpy()[None] / 255.0
        input_delta = float(np.max(np.abs(x - resized)))
        assert input_delta <= input_atol, f"Notebook preprocessing mismatch: {fixture['image']}: {input_delta}"
        max_input_delta = max(max_input_delta, input_delta)
        if np.issubdtype(inp['dtype'], np.integer):
            scale, zero = inp['quantization']
            limits = np.iinfo(inp['dtype'])
            tensor_input = np.clip(np.floor(x / scale + zero + .5), limits.min, limits.max).astype(inp['dtype'])
        else:
            tensor_input = x
        interpreter.set_tensor(inp['index'], tensor_input)
        interpreter.invoke()
        scores = interpreter.get_tensor(out['index'])[0].astype(np.float32)
        if np.issubdtype(out['dtype'], np.integer):
            scale, zero = out['quantization']
            scores = (scores - zero) * scale
        assert np.isfinite(scores).all() and np.all((scores >= 0) & (scores <= 1))
        assert abs(float(scores.sum()) - 1) <= tolerance
        reference = np.asarray(fixture['tflite'], dtype=np.float32)
        assert reference.shape == (22,) and np.isfinite(reference).all()
        output_delta = float(np.max(np.abs(scores - reference)))
        assert output_delta <= output_atol, f"Exported score mismatch: {fixture['image']}: {output_delta}"
        max_output_delta = max(max_output_delta, output_delta)
        if 'keras' in fixture:
            keras = np.asarray(fixture['keras'], dtype=np.float32)
            assert keras.shape == (22,) and np.isfinite(keras).all()
            max_keras_export_delta = max(max_keras_export_delta, float(np.max(np.abs(keras - reference))))
    return {
        'model_sha256': digest, 'architecture': contract['architecture'],
        'selected_format': contract['selected_format'], 'fixtures_verified': 22,
        'max_input_difference': max_input_delta, 'max_tflite_difference': max_output_delta,
        'max_notebook_keras_tflite_difference': max_keras_export_delta,
        'acceptance_enabled': contract['acceptance_enabled'],
        'calibration_status': contract['calibration_status'],
        'accuracy_note': 'Parity verifies deployment, not independent camera accuracy.'
    }


def main():
    parser = argparse.ArgumentParser(__doc__)
    parser.add_argument('bundle', type=Path)
    parser.add_argument('--parity', required=True, type=Path)
    parser.add_argument('--check-only', action='store_true', help='Verify without changing deployed files')
    parser.add_argument('--report', type=Path, help='Write validation evidence as JSON')
    args = parser.parse_args()
    project = Path(__file__).resolve().parents[2]
    assets = project / 'app/src/main/assets'
    current = json.loads((assets / 'class_mapping.json').read_text())
    report = validate_bundle(args.bundle, args.parity, current)
    print(json.dumps(report, indent=2))
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(report, indent=2) + '\n')
    if args.check_only:
        return
    # Validate everything before writing. Back up all current deployment artifacts.
    backup = project / 'tools/ml/backups' / datetime.now().strftime('%Y%m%d_%H%M%S_%f')
    backup.mkdir(parents=True)
    for name in ['model_int8.tflite', 'class_mapping.json', 'model_contract.json']:
        if (assets / name).exists(): shutil.copy2(assets / name, backup / name)
    target_parity = project / 'app/src/androidTest/assets/ml_parity'
    if target_parity.exists(): shutil.copytree(target_parity, backup / 'ml_parity')
    for name in ['model_int8.tflite', 'class_mapping.json', 'model_contract.json']:
        staging = assets / (name + '.pending')
        shutil.copy2(args.bundle / name, staging)
        staging.replace(assets / name)
    shutil.copytree(args.parity, target_parity, dirs_exist_ok=True)
    print('Installed model, labels, contract and fixtures. Backup:', backup)
    print('Diagnosis acceptance enabled:', report['acceptance_enabled'])
    print('Run ModelParityInstrumentedTest on a physical Android device before release.')


if __name__ == '__main__':
    main()

"""Validate and install a complete notebook android_bundle and matching parity fixtures."""
import argparse
import hashlib
import json
import shutil
from datetime import datetime
from pathlib import Path
import numpy as np
import tensorflow as tf


def main():
    parser = argparse.ArgumentParser(__doc__)
    parser.add_argument('bundle', type=Path)
    parser.add_argument('--parity', required=True, type=Path)
    args = parser.parse_args()
    project = Path(__file__).resolve().parents[2]
    assets = project / 'app/src/main/assets'
    contract = json.loads((args.bundle / 'model_contract.json').read_text())
    labels = json.loads((args.bundle / 'class_mapping.json').read_text())
    current = json.loads((assets / 'class_mapping.json').read_text())
    assert labels == current, 'Supported disease/care-guide keys or ordering changed'
    assert contract['labels'] == [labels[str(i)] for i in range(22)]
    assert contract['schema_version'] == 1 and contract['input_shape'] == [1, 224, 224, 3]
    assert contract['external_float_range'] == [0, 1] and contract['internal_normalization'] == '2*x-1'
    assert contract['resize'] == 'bilinear_half_pixel_float' and contract['color_format'] == 'RGB'
    model = args.bundle / 'model_int8.tflite'
    digest = hashlib.sha256(model.read_bytes()).hexdigest()
    assert digest == contract['model_sha256'], 'Model/contract hash mismatch'
    manifest = json.loads((args.parity / 'manifest.json').read_text())
    assert manifest['model_sha256'] == digest and len(manifest['fixtures']) == 22
    interpreter = tf.lite.Interpreter(model_path=str(model), num_threads=4)
    interpreter.allocate_tensors()
    inp = interpreter.get_input_details()[0]; out = interpreter.get_output_details()[0]
    assert inp['shape'].tolist() == [1,224,224,3] and out['shape'].tolist() == [1,22]
    assert np.dtype(inp['dtype']).name == contract['input_dtype'] and np.dtype(out['dtype']).name == contract['output_dtype']
    for key in ['confidence_thresholds', 'margin_thresholds']:
        values = np.asarray(contract[key])
        assert values.shape == (22,) and np.isfinite(values).all() and np.all((values >= 0) & (values <= 1.1))
    for fixture in manifest['fixtures']:
        for key in ['image', 'input']:
            path = (args.parity / fixture[key]).resolve()
            assert path.is_relative_to(args.parity.resolve()) and path.is_file()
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
    print('Diagnosis acceptance enabled:', contract['acceptance_enabled'])
    print('Run ModelParityInstrumentedTest on a physical Android device before release.')


if __name__ == '__main__':
    main()

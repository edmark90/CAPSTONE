"""Exercise notebook audit/train/export/calibration code on disposable SYNTHETIC images.

This checks execution and contracts; it measures no plant/disease accuracy.
"""
import argparse
import ast
import csv
import hashlib
import json
import os
import random
import re
import shutil
import tempfile
import time
from collections import Counter
from pathlib import Path
import numpy as np
import tensorflow as tf
from tensorflow import keras
from tensorflow.keras import layers
from tensorflow.keras.applications import MobileNetV2
from PIL import Image, ImageOps, ImageFilter
from sklearn.metrics import classification_report, confusion_matrix, f1_score, accuracy_score, precision_score, recall_score


def main():
    parser = argparse.ArgumentParser(__doc__)
    parser.add_argument('notebook', type=Path)
    args = parser.parse_args()
    notebook = json.loads(args.notebook.read_text(encoding='utf-8'))
    source = lambda i: ''.join(notebook['cells'][i]['source'])
    for i, cell in enumerate(notebook['cells']):
        if cell['cell_type'] == 'code': compile(source(i), f'cell_{i}', 'exec')
    project = Path(__file__).resolve().parents[2]
    labels = json.loads((project/'app/src/main/assets/class_mapping.json').read_text())
    classes = [labels[str(i)] for i in range(22)]
    with tempfile.TemporaryDirectory(prefix='spc-notebook-smoke-') as tmp:
        root = Path(tmp)/'data'; root.mkdir()
        output = Path(tmp)/'output'; output.mkdir()
        rng = np.random.default_rng(42)
        for name in classes:
            folder = root/name; folder.mkdir()
            for j in range(12):
                Image.fromarray(rng.integers(0, 256, (64, 96, 3), dtype=np.uint8)).save(folder/f'source{j:03d}.png')
        shutil.copyfile(root/classes[0]/'source000.png', root/classes[0]/'source000_flipped_1.png')
        # A separate exact copy under conflicting labels must exclude both copies.
        conflict = Image.fromarray(rng.integers(0, 256, (64, 96, 3), dtype=np.uint8))
        for name in classes[:2]: conflict.save(root/name/'conflict.png')
        (root/classes[0]/'corrupt.jpg').write_bytes(b'not an image')
        ns = dict(globals())
        ns.update(EXTRACT_DIR=root, DATASET_SUBDIR=None, DATASET_DIR=None, OUTPUT_DIR=str(output),
                  SEED=42, EXPECTED_CLASSES=22, EXPECTED_CLASS_NAMES=classes, SOURCE_GROUPS_CSV=None,
                  TRAIN_SPLIT=.70, VAL_SPLIT=.15, TEST_SPLIT=.15, MIN_IMAGES_PER_CLASS=7,
                  GROUP_AUGMENTED_IMAGES=True, IMG_SIZE=(224,224), IMG_SHAPE=(224,224,3),
                  BATCH_SIZE=4, NUM_CLASSES=22, DENSE_UNITS=128, DROPOUT_RATE=.3,
                  EPOCHS_PHASE1=1, EPOCHS_PHASE2=1, FINE_TUNE_LAYERS=50, RUN_INT8_EXPORT=True,
                  CALIBRATION_IMAGES=22, FIELD_VALIDATION_DIR=None, NEGATIVE_VALIDATION_DIR=None,
                  EXTERNAL_TEST_DIR=None, NEGATIVE_TEST_DIR=None, MIN_CALIBRATION_ACCEPTED=30,
                  MIN_NEGATIVE_VALIDATION=100, MAX_UNKNOWN_FALSE_ACCEPT_RATE=.05,
                  MAX_QUANT_ACCURACY_DROP=.003, MAX_QUANT_MACRO_F1_DROP=.005,
                  TARGET_ACCURACY=.90, EXPORT_FORMAT_OVERRIDE='float32')
        exec(source(4), ns)
        assert ns['audit_counts']['duplicate'] == 1
        assert ns['audit_counts']['conflicting_label'] == 2
        assert ns['audit_counts']['corrupt'] == 1
        assert sum(ns['class_counts'].values()) == 264
        assert np.isclose(ns['train_weights'].mean(), 1.0)
        assert ns['augmentation_family'](root/classes[0]/'x_bright_42.jpg') == 'x'
        assert ns['augmentation_family'](root/classes[0]/'x_JPG.rf.abcd1234.jpg') == 'x_jpg'
        exec(source(6), ns)
        full_val = ns['val_ds']
        ns['train_ds'] = ns['train_ds'].take(1); ns['val_ds'] = full_val.take(1)
        # Random small MobileNetV2: mechanics only, no ImageNet download or accuracy claims.
        ns['MobileNetV2'] = lambda **kw: MobileNetV2(**dict(kw, weights=None, alpha=.35))
        exec(source(10), ns)
        exec(source(12), ns)
        exec(source(14), ns)
        ns['val_ds'] = full_val
        exec(source(24), ns)
        exec(source(26), ns)
        exec(source(28), ns)
        contract = json.loads((output/'android_bundle/model_contract.json').read_text())
        assert not contract['acceptance_enabled']
        assert contract['labels'] == classes
        assert len(json.loads((output/'parity/manifest.json').read_text())['fixtures']) == 22
        assert contract['model_sha256'] == hashlib.sha256((output/'android_bundle/model_int8.tflite').read_bytes()).hexdigest()
        # Exercise successful and failing class calibration with known synthetic scores.
        cal_truth = np.repeat(np.arange(22), 40)
        cal_probs = np.full((len(cal_truth), 22), .02/21, np.float32)
        cal_probs[np.arange(len(cal_truth)), cal_truth] = .98
        negatives = np.full((100, 22), 1/22, np.float32)
        ns['FIELD_VALIDATION_DIR'] = 'positive'; ns['NEGATIVE_VALIDATION_DIR'] = 'negative'
        ns['camera_dataset'] = lambda directory, **kw: ([], cal_truth if directory == 'positive' else np.zeros(100, int), directory, set())
        ns['evaluate_tflite'] = lambda path, dataset: ({}, cal_probs if dataset == 'positive' else negatives, {})
        nodes = ast.parse(source(28)).body
        start = next(i for i,node in enumerate(nodes) if isinstance(node,ast.Assign) and isinstance(node.targets[0],ast.Name) and node.targets[0].id == 'thresholds')
        end = next(i for i,node in enumerate(nodes) if isinstance(node,ast.Assign) and isinstance(node.targets[0],ast.Name) and node.targets[0].id == 'field_metrics')
        calibration_code = compile(ast.Module(body=nodes[start:end],type_ignores=[]), 'calibration-smoke', 'exec')
        exec(calibration_code, ns)
        assert ns['acceptance_enabled'] and all(t <= 1 for t in ns['thresholds'])
        negatives[0] = 0; negatives[0,0] = 1.0
        exec(calibration_code, ns)
        assert ns['thresholds'][0] > 1 and ns['acceptance_enabled']
        # Confirm the opaque-augmentation guard really blocks a compromised split.
        shutil.copyfile(root/classes[0]/'source001.png', root/classes[0]/'unknown_augmented0001.png')
        # Make it unique so exact dedup does not safely discard it first.
        Image.fromarray(rng.integers(0,256,(64,96,3),dtype=np.uint8)).save(root/classes[0]/'unknown_augmented0001.png')
        try:
            exec(source(4), ns)
            raise AssertionError('Opaque source provenance guard did not run')
        except ValueError as exc:
            assert 'lack original plant/photo provenance' in str(exc), exc
        result = {'syntax_cells':'passed', 'audit_duplicate_conflict_corrupt_guards':'passed',
                  'grouped_split_and_source_weights':'passed', 'two_phase_mobilenet_training':'passed_on_synthetic_images',
                  'float32_float16_int8_export':'passed', 'validation_selection_and_python_parity':'passed',
                  'uncalibrated_diagnosis_guard':'passed', 'validation_calibration_and_unknown_class_disabling':'passed', 'opaque_augmentation_guard':'passed',
                  'disease_accuracy':'not measured'}
        (project/'tools/ml/verification/notebook_smoke.json').write_text(json.dumps(result, indent=2))
        print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()

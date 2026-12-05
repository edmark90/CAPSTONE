"""Generate Python TFLite fixtures for the current bundled model; not an accuracy test."""
import argparse
import hashlib
import io
import json
import zipfile
from pathlib import Path
import numpy as np
import tensorflow as tf
from PIL import Image, ImageOps


def main():
    parser = argparse.ArgumentParser(__doc__)
    parser.add_argument('dataset_zip')
    args = parser.parse_args()
    project = Path(__file__).resolve().parents[2]
    assets = project / 'app/src/main/assets'
    output = project / 'app/src/androidTest/assets/ml_parity'
    output.mkdir(parents=True, exist_ok=True)
    labels = json.loads((assets / 'class_mapping.json').read_text())
    model = assets / 'model_int8.tflite'
    interpreter = tf.lite.Interpreter(model_path=str(model), num_threads=4)
    interpreter.allocate_tensors()
    inp = interpreter.get_input_details()[0]
    out = interpreter.get_output_details()[0]
    fixtures = []

    def predict(x):
        if np.issubdtype(inp['dtype'], np.integer):
            scale, zero = inp['quantization']
            limits = np.iinfo(inp['dtype'])
            x = np.clip(np.floor(x / scale + zero + .5), limits.min, limits.max).astype(inp['dtype'])
        interpreter.set_tensor(inp['index'], x[None])
        interpreter.invoke()
        p = interpreter.get_tensor(out['index'])[0].astype(np.float32)
        if np.issubdtype(out['dtype'], np.integer):
            scale, zero = out['quantization']
            p = (p - zero) * scale
        return p

    changed = 0
    with zipfile.ZipFile(args.dataset_zip) as archive:
        names = archive.namelist()
        for idx in range(len(labels)):
            label = labels[str(idx)]
            name = next(n for n in names if Path(n).parent.name == label and Path(n).suffix.lower() in {'.png', '.jpg', '.jpeg'})
            with Image.open(io.BytesIO(archive.read(name))) as src:
                image = ImageOps.exif_transpose(src).convert('RGB')
            image.thumbnail((640, 640), Image.Resampling.BILINEAR)
            fixture = f'class_{idx:02d}'
            image.save(output / f'{fixture}.png')
            x = tf.image.resize(np.asarray(image, np.float32), [224, 224], method='bilinear', antialias=False).numpy() / 255
            x.astype('<f4').tofile(output / f'{fixture}.f32')
            p = predict(x)
            wrong = predict(x * 2 - 1)
            changed += int(p.argmax() != wrong.argmax())
            assert np.isfinite(p).all() and np.all(p >= 0) and abs(float(p.sum()) - 1) < .03
            fixtures.append({'image':f'{fixture}.png', 'input':f'{fixture}.f32', 'tflite':p.tolist(), 'expected_class':label})
    manifest = {'model_sha256':hashlib.sha256(model.read_bytes()).hexdigest(), 'input_atol':2e-6,
                'output_atol':0.001 if out['dtype'] == np.float32 else 0.02,
                'keras_verified':False, 'fixtures':fixtures}
    (output / 'manifest.json').write_text(json.dumps(manifest, indent=2))
    result = {'fixtures':len(fixtures), 'input_dtype':np.dtype(inp['dtype']).name, 'output_dtype':np.dtype(out['dtype']).name,
              'winners_changed_by_double_normalization':changed, 'keras_parity':'requires matching retrained Keras checkpoint',
              'android_parity':'requires device', 'accuracy':'not measured; these fixtures are not independent test images'}
    (project / 'tools/ml/verification/python_parity.json').write_text(json.dumps(result, indent=2))
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()

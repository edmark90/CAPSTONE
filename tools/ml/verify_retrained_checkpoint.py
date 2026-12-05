import os,json,time,sys
os.environ['TF_ENABLE_ONEDNN_OPTS']='0'
os.environ['TF_CPP_MIN_LOG_LEVEL']='2'
from pathlib import Path
import numpy as np
import tensorflow as tf
from PIL import Image,ImageOps
root=Path.cwd();source=root/'tools/ml/retrained_20261205';parity=source/'parity'
tf.config.threading.set_intra_op_parallelism_threads(4);tf.config.threading.set_inter_op_parallelism_threads(1)
# A newer Colab Keras emits an optional null Dense serialization field that this
# local Keras does not recognize. Remove only that null config field in a temporary
# copy; the checkpoint weight bytes and all mathematical settings stay identical.
import tempfile,zipfile
compat_dir=tempfile.TemporaryDirectory(prefix='spc-keras-compat-')
compat=Path(compat_dir.name)/'model.keras'
removed=[]
def compat_config(value):
 if isinstance(value,dict):
  if 'quantization_config' in value and value['quantization_config'] is None:
   value.pop('quantization_config');removed.append('quantization_config:null')
  for child in value.values():compat_config(child)
 elif isinstance(value,list):
  for child in value:compat_config(child)
with zipfile.ZipFile(source/'model.keras') as original, zipfile.ZipFile(compat,'w') as target:
 for item in original.infolist():
  data=original.read(item)
  if item.filename=='config.json':
   config=json.loads(data);compat_config(config);data=json.dumps(config).encode('utf-8')
  target.writestr(item,data)
model=tf.keras.models.load_model(compat,compile=False)
print('Local TensorFlow',tf.__version__,'Keras',tf.keras.__version__,'null serialization fields removed',len(removed),flush=True)
i=tf.lite.Interpreter(model_path=str(source/'android_bundle/model_int8.tflite'),num_threads=4);i.allocate_tensors()
inp=i.get_input_details()[0];out=i.get_output_details()[0]
m=json.loads((parity/'manifest.json').read_text());rows=[]
for f in m['fixtures']:
 x=np.fromfile(parity/f['input'],dtype='<f4').reshape(1,224,224,3)
 with Image.open(parity/f['image']) as image: rgb=np.asarray(image.convert('RGB'),np.float32)
 cpu_input=tf.image.resize(rgb,(224,224),method='bilinear',antialias=False).numpy()[None]/255
 input_delta=float(np.max(np.abs(x-cpu_input)))
 if '--write-cpu-fixtures' in sys.argv: x=cpu_input
 kp=model(x,training=False).numpy()[0];i.set_tensor(inp['index'],x);i.invoke();tp=i.get_tensor(out['index'])[0]
 if '--write-cpu-fixtures' in sys.argv: x[0].astype('<f4').tofile(root/'app/src/androidTest/assets/ml_parity'/f['input'])
 rows.append({'image':f['image'],'expected_class':f['expected_class'],'keras_cpu':kp.tolist(),'tflite_cpu':tp.tolist(),
 'max_keras_cpu_tflite_difference':float(np.max(np.abs(kp-tp))),
 'max_colab_keras_cpu_difference':float(np.max(np.abs(kp-np.array(f['keras'])))),
 'max_colab_tflite_cpu_difference':float(np.max(np.abs(tp-np.array(f['tflite'])))),
 'max_colab_cpu_input_difference':input_delta,'keras_cpu_top1':int(kp.argmax()),'tflite_top1':int(tp.argmax())})
p=root/'tools/ml/verification/retrained_checkpoint_parity.json'
report={'tensorflow_version':tf.__version__,'reference':'Matching saved Keras checkpoint evaluated on CPU with oneDNN disabled',
 'max_keras_cpu_tflite_difference':max(r['max_keras_cpu_tflite_difference'] for r in rows),
 'max_colab_keras_cpu_difference':max(r['max_colab_keras_cpu_difference'] for r in rows),
 'max_colab_tflite_cpu_difference':max(r['max_colab_tflite_cpu_difference'] for r in rows),
 'max_colab_cpu_input_difference':max(r['max_colab_cpu_input_difference'] for r in rows),
 'all_cpu_keras_tflite_top1_match':all(r['keras_cpu_top1']==r['tflite_top1'] for r in rows),'fixtures':rows}
p.write_text(json.dumps(report,indent=2))
if '--write-cpu-fixtures' in sys.argv:
 destination=root/'app/src/androidTest/assets/ml_parity/manifest.json'
 current=json.loads(destination.read_text())
 for fixture,row in zip(current['fixtures'],rows):
  assert fixture['image']==row['image']
  fixture.setdefault('tflite_colab',fixture['tflite'])
  fixture['keras']=row['keras_cpu'];fixture['tflite']=row['tflite_cpu']
 current['input_reference']='TensorFlow CPU full-image bilinear; original Colab inputs retained in tools/ml/retrained_20261205/parity'
 current['max_colab_cpu_input_difference']=report['max_colab_cpu_input_difference']
 current['max_cpu_keras_tflite_difference']=report['max_keras_cpu_tflite_difference']
 destination.write_text(json.dumps(current,indent=2)+'\n')
print(json.dumps({k:v for k,v in report.items() if k!='fixtures'},indent=2))
photo=root/'tools/ml/verification/recent_app_upload.jpg'
if photo.exists():
 with Image.open(photo) as im:rgb=np.asarray(ImageOps.exif_transpose(im).convert('RGB'),np.float32)
 x=tf.image.resize(rgb,(224,224),method='bilinear',antialias=False).numpy()[None]/255
 i.set_tensor(inp['index'],x);i.invoke();pr=i.get_tensor(out['index'])[0];order=pr.argsort()[::-1]
 result={'source':'most recent app upload cache; not confirmed to be the image in the current complaint',
 'top1':m['fixtures'][int(order[0])]['expected_class'],'score':float(pr[order[0]]),'margin':float(pr[order[0]]-pr[order[1]]),'passes_80_15':bool(pr[order[0]]>=.8 and pr[order[0]]-pr[order[1]]>=.15)}
 (root/'tools/ml/verification/recent_upload_scores.json').write_text(json.dumps(result,indent=2));print(json.dumps(result,indent=2))

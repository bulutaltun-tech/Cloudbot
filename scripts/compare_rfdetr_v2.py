import torch, numpy as np, onnx, onnxruntime as ort, json, time, hashlib, pathlib, zipfile, io
from PIL import Image
from rfdetr import RFDETRNano
from onnx import numpy_helper, helper, TensorProto
torch.set_num_threads(2)
ck=torch.load('weights.pt',map_location='cpu',weights_only=True)
m=RFDETRNano(pretrain_weights=None,num_classes=712,device='cpu')
net=m.model.model
s=net.load_state_dict(ck['model'],strict=False);assert s.missing_keys==['_kp_active_mask'] and not s.unexpected_keys
net.eval()
source='exported/rfdetr-nano.onnx'; target='exported/cloudbot-rfdetr-nano-v2.onnx'
model=onnx.load(source)
with zipfile.ZipFile('dataset.zip') as z:
 cats=json.loads(z.read('train/_annotations.coco.json'))['categories']
 assert [c['id'] for c in cats]==list(range(713))
 names=[c['name'] for c in cats[1:]]
 assert len(names)==712
for i,n in {683:'wheat',31:'barn',141:'corn',389:'house',272:'empty-field',320:'friends-button',116:'chicken-coop'}.items():assert names[i]==n
meta=json.loads(next(x.value for x in model.metadata_props if x.key=='rfdetr_inference'));meta['class_names']=names
onnx.helper.set_model_props(model,{'rfdetr_inference':json.dumps(meta),'class_names':json.dumps(names),'source_sha256':hashlib.sha256(pathlib.Path('weights.pt').read_bytes()).hexdigest(),'weight_encoding':'fp16_storage_fp32_compute'})
# Keep execution FP32, store large initializer weights as fp16, Cast to float32.
nodes=[]; init=[]
for t in model.graph.initializer:
 if t.data_type==TensorProto.FLOAT:
  a=numpy_helper.to_array(t)
  if a.size>=1024 and np.isfinite(a).all() and np.abs(a).max()<=65504:
   name=t.name+'__fp16_storage'; init.append(numpy_helper.from_array(a.astype(np.float16),name)); nodes.append(helper.make_node('Cast',[name],[t.name],to=TensorProto.FLOAT)); continue
 init.append(t)
old=list(model.graph.node); del model.graph.node[:]; model.graph.node.extend(nodes+old);del model.graph.initializer[:];model.graph.initializer.extend(init)
onnx.checker.check_model(model);onnx.save(model,target)
opts=ort.SessionOptions();opts.intra_op_num_threads=2;opts.inter_op_num_threads=1
a=ort.InferenceSession(source,opts,providers=['CPUExecutionProvider']); b=ort.InferenceSession(target,opts,providers=['CPUExecutionProvider'])
z=zipfile.ZipFile('dataset.zip'); ds=json.loads(z.read('test/_annotations.coco.json')); images=ds['images']; samples=[images[i] for i in [0,1,2,20,40,100,180,250,320,381]]
records=[]
for im in samples:
 image=Image.open(io.BytesIO(z.read('test/'+im['file_name']))).convert('RGB').resize((384,384),Image.Resampling.BILINEAR)
 x=((np.asarray(image,dtype=np.float32)/255-np.array(m.means,np.float32))/np.array(m.stds,np.float32)).transpose(2,0,1)[None].copy()
 with torch.inference_mode(): y=net(torch.from_numpy(x))
 p,l=y['pred_boxes'].numpy(),y['pred_logits'].numpy(); u,v=a.run(None,{'input':x}); t=time.monotonic(); q,k=b.run(None,{'input':x});ms=(time.monotonic()-t)*1000
 # Compare source export first, then compressed. Query order should agree for high-confidence results via spatial + class matching.
 def detect(box,log):
  scores=1/(1+np.exp(-np.clip(log[0,:,1:713],-80,80))); inds=np.argwhere(scores>=.55); return [(int(j),float(scores[i,j]),box[0,i]) for i,j in inds]
 def match(x,y):
  if not x:return 1. if not y else 0.
  def iou(a,b):
   a=np.r_[a[:2]-a[2:]/2,a[:2]+a[2:]/2]; b=np.r_[b[:2]-b[2:]/2,b[:2]+b[2:]/2]
   inter=np.maximum(0,np.minimum(a[2:],b[2:])-np.maximum(a[:2],b[:2])).prod(); return inter/((a[2:]-a[:2]).prod()+(b[2:]-b[:2]).prod()-inter+1e-9)
  return sum(any(c==d and abs(s-t)<.04 and iou(box,bb)>.90 for d,t,bb in y) for c,s,box in x)/len(x)
 dp,du,dq=detect(p,l),detect(u,v),detect(q,k)
 r={'image_id':im['id'],'pytorch_count':len(dp),'fp32_count':len(du),'compressed_count':len(dq),'source_match':match(dp,du),'compressed_match':match(dp,dq),'compressed_reverse_match':match(dq,dp),'latency_ms':round(ms,1)}
 print(r,flush=True);records.append(r)
print('SIZE',pathlib.Path(target).stat().st_size,flush=True)
pathlib.Path('equivalence.json').write_text(json.dumps(records,indent=2))
assert all(r['source_match']>=.98 and r['compressed_match']>=.95 and r['compressed_reverse_match']>=.95 for r in records)

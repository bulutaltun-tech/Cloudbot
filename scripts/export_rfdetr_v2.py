import torch, os, hashlib, pathlib
from rfdetr import RFDETRNano
torch.set_num_threads(2)
assert hashlib.sha256(pathlib.Path('weights.pt').read_bytes()).hexdigest()=='6b00d82635bdc94bc5706aaeeebf42dfe167d19399b87e75b2490b05999cc2ed'
ck=torch.load('weights.pt',map_location='cpu',weights_only=True)
m=RFDETRNano(pretrain_weights=None,num_classes=712,device='cpu')
net=m.model.model
print('model loaded', type(net),flush=True)
state=net.load_state_dict(ck['model'],strict=False); assert state.missing_keys==['_kp_active_mask'] and not state.unexpected_keys; print(state,flush=True)
net.eval()
x=torch.zeros(1,3,384,384)
with torch.inference_mode():
 y=net(x)
 print('outputs',[(k,tuple(v.shape)) for k,v in y.items() if isinstance(v,torch.Tensor)],flush=True)
print('means',m.means,'std',m.stds,flush=True)
m.export(output_dir='exported',shape=(384,384),opset_version=17,verbose=False,fp16=False)

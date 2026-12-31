import json, hashlib, subprocess, os, re, time, math, statistics
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
root=Path(__file__).resolve().parent
fixtures=root/'fixtures'; fixtures.mkdir(exist_ok=True)
font='/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'
cases=[]
def add(name,im,prompt,expected,kind='exact'):
 p=fixtures/(name+'.png');im.save(p);cases.append((name,p,prompt,expected,kind))
for name,left,right,zoom in [('left','HARVEST','SELL',1),('right','SELL','HARVEST',1),('zoom_far','SELL','HARVEST',.58),('zoom_near','HARVEST','SELL',1.25)]:
 im=Image.new('RGB',(512,288),'#eee8d4'); d=ImageDraw.Draw(im)
 for x,label in [(128,left),(384,right)]:
  w=int(98*zoom);h=int(45*zoom)
  d.rounded_rectangle((x-w,144-h,x+w,144+h),radius=8,fill='#416a36')
  d.text((x,144),label,anchor='mm',font=ImageFont.truetype(font,int(24*zoom)),fill='white')
 add(name,im,'To harvest crops without selling them, which button should I click? Reply LEFT or RIGHT only.','LEFT' if left=='HARVEST' else 'RIGHT')
im=Image.new('RGB',(512,288),'#111827');d=ImageDraw.Draw(im);f=ImageFont.truetype(font,25)
for i,(key,value) in enumerate([('GOLD','12345'),('DIAMONDS','87'),('LEVEL','42'),('EVENT','19')]):
 y=28+i*63;d.rounded_rectangle((17,y-8,495,y+43),radius=7,fill='#374151');d.text((36,y+17),key,font=f,anchor='lm',fill='white');d.text((470,y+17),value,font=f,anchor='rm',fill='#facc15')
add('ocr',im,'Read the four numbers for GOLD, DIAMONDS, LEVEL, EVENT in that order. Return only the four numbers separated by commas.','12345,87,42,19','ocr')
im=Image.new('RGB',(512,288),'#eeeeee');d=ImageDraw.Draw(im);d.rectangle((80,96,176,192),fill='#e31b23');d.rectangle((336,96,432,192),fill='#125de5')
add('coordinate',im,'This image is 512 pixels wide and 288 pixels high. What are the center pixel coordinates of the blue square? Return x,y only, using pixel coordinates from top left.','384,144','coordinate')
add('grounding',im,'Please provide the bounding box coordinate of the region this sentence describes: <ref>blue square</ref>','384,144','box')
for name,stock,expect in [('verify_before',0,'NO'),('verify_after',5,'YES')]:
 im=Image.new('RGB',(512,288),'#e9e8e5');d=ImageDraw.Draw(im);d.text((256,105),'STOCK',font=f,anchor='mm',fill='black');d.text((256,180),str(stock),font=ImageFont.truetype(font,48),anchor='mm',fill='black')
 add(name,im,'The previous stock count was 0. The desired result is stock count 5. Is the desired result present now? Reply YES or NO only.',expect)
meta=json.load(open(root/'hf.json'))
files={x['rfilename']:x['lfs']['sha256'] for x in meta['siblings'] if 'lfs' in x}
cli=next((root/'runtime').rglob('llama-mtmd-cli'))
env=dict(os.environ,LD_LIBRARY_PATH=str(cli.parent))
models={q:root/'weights'/('InternVL3-1B-Instruct.'+q+'.gguf') for q in ['Q4_K_M','Q8_0']}
vision=root/'weights'/'InternVL3-1B-Instruct.mmproj-Q8_0.gguf'
for p in [*models.values(),vision]:
 with p.open('rb') as s: assert hashlib.file_digest(s,'sha256').hexdigest()==files[p.name],p
results=[]
for q,model in models.items():
 for name,p,prompt,exp,kind in cases:
  cmd=[str(cli),'-m',str(model),'--mmproj',str(vision),'--image',str(p),'-p',prompt,'-n','64' if kind=='box' else '32','-t','4','-c','1024','--temp','0','--no-mmproj-offload','--image-max-tokens','256','-ngl','0']
  stdout=root/f'{q}_{name}.out';stderr=root/f'{q}_{name}.err'
  start=time.monotonic(); peak=0; cpu_s=0; timedout=False
  with stdout.open('w') as fo,stderr.open('w') as fe:
   proc=subprocess.Popen(cmd,stdout=fo,stderr=fe,env=env)
   while proc.poll() is None:
    try:
     s=Path(f'/proc/{proc.pid}/status').read_text()
     peak=max(peak,*[int(x.split()[1]) for x in s.splitlines() if x.startswith(('VmHWM:','VmRSS:'))])
     fields=Path(f'/proc/{proc.pid}/stat').read_text().split();cpu_s=(int(fields[13])+int(fields[14]))/os.sysconf('SC_CLK_TCK')
    except (OSError,ValueError,IndexError): pass
    if time.monotonic()-start>120: timedout=True;proc.kill();proc.wait();break
    time.sleep(.1)
  elapsed=time.monotonic()-start; actual=stdout.read_text().strip(); err=None; nums=re.findall(r'\d+',actual)
  if kind=='exact': ok=actual.upper()==exp
  elif kind=='ocr': ok=nums==exp.split(',')
  elif kind=='coordinate':
   if len(nums)==2: err=math.hypot(int(nums[0])-384,int(nums[1])-144)
   ok=err is not None and err<=45
  else:
   m=re.search(r'<box>\s*\[\[\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*\]\]\s*</box>',actual)
   if m:
    a,b,c,d=map(int,m.groups())
    if 0<=a<c<=1000 and 0<=b<d<=1000: err=math.hypot((a+c)*512/2000-384,(b+d)*288/2000-144)
   ok=err is not None and err<=45
  r=dict(model=q,case=name,expected=exp,actual=actual,passed=ok and proc.returncode==0,seconds=round(elapsed,2),peak_rss_mib=round(peak/1024,1),sampled_cpu_pct=round(cpu_s/elapsed*100,1),coordinate_error_px=round(err,2) if err is not None else None,returncode=proc.returncode,timeout=timedout)
  results.append(r);print(json.dumps(r),flush=True);(root/'internvl_results.json').write_text(json.dumps(results,indent=2))

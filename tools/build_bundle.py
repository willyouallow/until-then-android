#!/usr/bin/env python3
"""Build the distributable patch archive; no game pack is needed or included."""
import argparse,hashlib,json,pathlib,zipfile
ROOT=pathlib.Path(__file__).resolve().parents[1]
def build(output):
 manifest=json.loads((ROOT/'patches/manifest.json').read_text())
 assets={}
 for target in manifest['targets']:
  for source in target['sources']:
   name=source['patch'];path=pathlib.PurePosixPath(name)
   if path.is_absolute() or '..' in path.parts:raise ValueError('Unsafe patch path')
   assets[name]=(ROOT/'patches'/name).read_bytes()
 overlay=(ROOT/'src/touch/TouchOverlay.gd').read_text().strip()
 hunks=json.loads(assets['hunks/InputLoader.gd.json'])['hunks']
 if overlay not in '\n'.join(line for h in hunks for line in h['ins']):
  raise ValueError('TouchOverlay.gd differs from the InputLoader patch; regenerate the compatibility profile')
 fingerprint={k:v for k,v in manifest.items() if k!='revision'}
 fingerprint['patches']={name:hashlib.sha256(data).hexdigest() for name,data in sorted(assets.items())}
 manifest['revision']=hashlib.sha256(json.dumps(fingerprint,sort_keys=True,separators=(',',':')).encode()).hexdigest()
 assets['manifest.json']=(json.dumps(manifest,sort_keys=True,separators=(',',':'))+'\n').encode()
 output.parent.mkdir(parents=True,exist_ok=True)
 with zipfile.ZipFile(output,'w',compression=zipfile.ZIP_DEFLATED,compresslevel=9) as archive:
  for name,data in sorted(assets.items()):
   info=zipfile.ZipInfo(name,(1980,1,1,0,0,0));info.compress_type=zipfile.ZIP_DEFLATED;info.external_attr=0o644<<16;archive.writestr(info,data)
 print(f'{len(manifest["targets"])} required targets, {len(assets)} assets, revision {manifest["revision"]}')
 return manifest
if __name__=='__main__':
 parser=argparse.ArgumentParser();parser.add_argument('--output',type=pathlib.Path,default=ROOT/'patch_bundle.zip');args=parser.parse_args();build(args.output)

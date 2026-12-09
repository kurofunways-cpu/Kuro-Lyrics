"""Export official torchvision Kinetics weights and check ONNX parity.
The APK embeds the digest; the large model is a separate release asset."""
import hashlib, json, pathlib
import numpy as np
import torch
import onnxruntime as ort
from torchvision.models.video import r3d_18, R3D_18_Weights

torch.set_num_threads(2)
weights=R3D_18_Weights.KINETICS400_V1
model=r3d_18(weights=weights).eval()
classes=weights.meta["categories"]
groups={
 "Dança": ["dancing", "breakdancing", "tango", "salsa"],
 "Ação": ["punching person", "wrestling", "kickboxing", "capoeira", "sword fighting", "martial arts", "tai chi"],
 "Correndo": ["running", "jogging"],
 "Caminhando": ["walking the dog", "walking"],
 "Beijo": ["kissing"],
 "Abraço": ["hugging"],
 "Choro": ["crying"],
 "Alegria": ["laughing"],
 "Música": ["playing guitar", "playing piano", "playing violin", "playing drums"],
 "Comida": ["eating"],
 "Praia / piscina": ["swimming"],
}
mapping={}
for category, keys in groups.items():
    for i, label in enumerate(classes):
        if any(key in label for key in keys):
            mapping[str(i)]=category
assert len(classes)==400 and "Dança" in mapping.values() and "Ação" in mapping.values()
outdir=pathlib.Path("dist");outdir.mkdir(exist_ok=True)
tmp=outdir/"action-export.onnx"
x=torch.randn(1,3,16,112,112,generator=torch.Generator().manual_seed(7))
with torch.no_grad():
    expected=model(x).numpy()
    torch.onnx.export(model,x,str(tmp),input_names=["video"],output_names=["logits"],opset_version=17,do_constant_folding=True)
options=ort.SessionOptions();options.intra_op_num_threads=2;options.inter_op_num_threads=1
session=ort.InferenceSession(str(tmp),sess_options=options,providers=["CPUExecutionProvider"])
actual=session.run(["logits"],{"video":x.numpy()})[0]
assert actual.shape==(1,400) and np.isfinite(actual).all()
np.testing.assert_allclose(actual,expected,rtol=0.002,atol=0.002)
with tmp.open("rb") as file: sha=hashlib.file_digest(file,"sha256").hexdigest()
size=tmp.stat().st_size
assert 0<size<160*1024*1024
name="action-r3d18-"+sha+".onnx"
tmp.rename(outdir/name)
assets=pathlib.Path("app/src/main/assets");assets.mkdir(parents=True,exist_ok=True)
(assets/"action_model.json").write_text(json.dumps({"name":name,"sha256":sha,"size":size,"mapping":mapping},ensure_ascii=False),encoding="utf-8")
print("R3D-18 ONNX parity OK; model bytes",size,"mapped classes",len(mapping))

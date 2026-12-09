import hashlib, json, pathlib, tempfile, urllib.request
import numpy as np
import onnxruntime as ort
from tokenizers import Tokenizer

BASE="https://huggingface.co/Xenova/clip-vit-base-patch16/resolve/342fdf2f67aded64d138ff074745fb4a5d2bba5f/"
VISION_SHA="44eece4fe5fe4e0359a88268a327adf758633a1aade3917690b952bef1501f96"
LABELS = {
    "Romance": ["a romantic anime scene, a loving couple together", "an affectionate embrace between two anime characters"],
    "Ação": ["anime action scene, a battle or martial arts fight", "anime characters fighting and attacking"],
    "Sangue": ["an anime scene with visible blood or a bleeding injury", "blood stains in an animated scene"],
    "Choro": ["an anime character crying with tears running down the face", "a person sobbing with tears"],
    "Tristeza": ["a sad distressed anime character with a sorrowful expression", "a melancholy anime scene of grief"],
    "Fogo": ["an anime scene of visible flames and burning fire", "a fire or fiery explosion"],
    "Morte": ["an anime scene depicting a character lying lifeless or a funeral", "a tragic death scene in animation"],
    "Beijo": ["two anime characters kissing on the lips", "a romantic kiss between anime characters"],
    "Dança": ["anime characters dancing to music", "an animated dance performance"],
    "Praia / piscina": ["anime characters swimming or wearing ordinary swimwear at the beach", "an animated pool or beach scene"],
    "Alegria": ["a happy smiling anime character", "anime characters laughing joyfully"],
    "Raiva": ["an angry anime character shouting", "an animated character with a furious expression"],
    "Medo": ["a frightened anime character with a fearful expression", "an anime horror scene of fear"],
    "Chuva": ["rain falling in an anime scene", "an anime character in a rainy street"],
    "Natureza": ["a landscape in anime, trees mountains or a forest", "an animated natural landscape"],
    "Cidade": ["anime city streets and buildings", "an animated urban skyline"],
    "Conversando": ["anime characters talking to one another", "a dialogue scene between anime characters"],
    "Abraço": ["two anime characters hugging each other", "an animated embrace"],
    "Céu": ["an anime sky with clouds and atmospheric scenery", "a wide shot of the sky at sunset"],
    "Noite": ["a nighttime anime scene", "a dark nighttime city or landscape"],
    "Personagem": ["a close-up of an anime character standing still", "a portrait of an animated character"],
    "Mãos": ["close-up of hands in anime", "an animated hand gesture"],
    "Objetos": ["an anime close-up of an object or artifact", "a still life of objects in an animated film"],
    "Caminhando": ["anime character walking along a road", "an animated character walking"],
    "Correndo": ["anime character running or sprinting", "a chase scene with a running character"],
    "Água": ["water, ocean, lake or waves in an anime scene", "an animated water landscape"],
    "Luz": ["a glowing light, luminous magic or light rays in anime", "an animated scene of light and shadows"],
    "Veículos": ["a vehicle, car, train or spaceship in anime", "an animated vehicle scene"],
    "Fantasia": ["surreal fantasy imagery in an animated film", "a mysterious supernatural anime scene"],
    "Interior": ["an anime scene inside a room or building", "animated indoor scenery"],
    "Silêncio": ["a quiet still anime landscape or contemplative character", "a peaceful atmospheric animated scene"]
}
def download(name, target):
    urllib.request.urlretrieve(BASE+name,target)
def normalize(x):
    return x/np.maximum(np.linalg.norm(x,axis=-1,keepdims=True),1e-12)

with tempfile.TemporaryDirectory() as tmp:
    tmp=pathlib.Path(tmp)
    download("tokenizer.json",tmp/"tokenizer.json")
    download("onnx/text_model_quantized.onnx",tmp/"text.onnx")
    tokenizer=Tokenizer.from_file(str(tmp/"tokenizer.json"))
    tokenizer.enable_truncation(max_length=77)
    tokenizer.enable_padding(length=77,pad_id=49407,pad_token="<|endoftext|>")
    sess=ort.InferenceSession(str(tmp/"text.onnx"),providers=["CPUExecutionProvider"])
    embeddings=[]
    for label, prompts in LABELS.items():
        enc=tokenizer.encode_batch(prompts)
        ids=np.asarray([e.ids for e in enc],dtype=np.int64)
        mask=np.asarray([e.attention_mask for e in enc],dtype=np.int64)
        values={"input_ids":ids,"attention_mask":mask,"position_ids":np.broadcast_to(np.arange(77,dtype=np.int64),ids.shape).copy()}
        feed={i.name:values[i.name].astype(np.int32 if i.type=="tensor(int32)" else np.int64) for i in sess.get_inputs()}
        out=sess.run(["text_embeds"],feed)[0]
        vector=normalize(normalize(out).mean(axis=0))
        assert vector.shape==(512,) and np.isfinite(vector).all()
        embeddings.append({"label":label,"vector":vector.tolist()})
    download("onnx/vision_model_quantized.onnx",tmp/"vision.onnx")
    assert hashlib.sha256((tmp/"vision.onnx").read_bytes()).hexdigest()==VISION_SHA
    vision=ort.InferenceSession(str(tmp/"vision.onnx"),providers=["CPUExecutionProvider"])
    out=vision.run(["image_embeds"],{"pixel_values":np.zeros((1,3,224,224),dtype=np.float32)})[0]
    assert out.shape==(1,512) and np.isfinite(out).all()
    asset=pathlib.Path("app/src/main/assets")
    asset.mkdir(parents=True,exist_ok=True)
    (asset/"scene_labels.json").write_text(json.dumps(embeddings,ensure_ascii=False),encoding="utf-8")
    print("CLIP text embeddings and vision inference validated:",len(embeddings),"categories")

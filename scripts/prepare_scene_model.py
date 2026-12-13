import csv, hashlib, json, pathlib, tempfile, urllib.request
import numpy as np
import onnxruntime as ort

BASE="https://huggingface.co/SmilingWolf/wd-convnext-tagger-v3/resolve/7c4015e3bfa5e29dcee87ba0e7897d1e7604922d/"
SHA="1b8a7abf13d9b8368267df47501d523789c4aeae66b2296ad98483239dfa32eb"
# Explicit visible features only. Do not equate weapons with fighting,
# closed eyes with death, blushing with romance, or red color with blood.
GROUPS={
 "Mãos": (.45, ["hands", "hand_focus", "clasped_hands", "own_hands_together", "hands_together", "hand_up", "hand_holding", "holding_hands", "praying"]),
 "Sangue": (.55, ["blood", "blood_on_face", "blood_on_clothes", "blood_on_hands", "blood_splatter", "bleeding"]),
 "Choro": (.45, ["tears", "crying", "tearing_up", "crying_with_eyes_open", "crying_with_eyes_closed"]),
 "Tristeza": (.45, ["sad", "sadness", "depressed"]),
 "Fogo": (.45, ["fire", "flame", "flames", "burning", "on_fire"]),
 "Explosão": (.45, ["explosion"]),
 "Morte": (.65, ["dead", "corpse", "dead_body", "death"]),
 "Beijo": (.55, ["kiss", "kissing", "kiss_on_lips", "kissing_on_lips"]),
 "Romance": (.55, ["holding_hands", "kiss", "kissing", "kiss_on_lips", "kissing_on_lips"]),
 "Abraço": (.50, ["hug", "hugging", "embrace", "hug_from_behind"]),
 "Ação": (.55, ["fighting", "battle", "combat", "punching", "kicking"]),
 "Armas": (.50, ["weapon", "sword", "gun", "holding_weapon"]),
 "Dança": (.55, ["dancing", "dance"]),
 "Alegria": (.45, ["smile", "laughing", "happy", "grin"]),
 "Raiva": (.50, ["angry", "anger", "furious"]),
 "Medo": (.50, ["scared", "fear", "terrified"]),
 "Chuva": (.45, ["rain", "raining"]),
 "Céu": (.45, ["sky", "cloud", "blue_sky", "cloudy_sky", "sunset"]),
 "Noite": (.45, ["night", "night_sky", "starry_sky"]),
 "Natureza": (.45, ["tree", "forest", "mountain", "grass", "flower", "landscape", "scenery"]),
 "Cidade": (.45, ["city", "cityscape", "building", "street", "skyscraper"]),
 "Água": (.45, ["water", "ocean", "sea", "river", "lake", "waves"]),
 "Praia / piscina": (.50, ["beach", "pool", "swimming_pool", "swimming"]),
 "Caminhando": (.50, ["walking"]),
 "Correndo": (.50, ["running", "sprinting"]),
 "Veículos": (.45, ["car", "motor_vehicle", "train", "airplane", "spaceship", "motorcycle"]),
 "Interior": (.50, ["indoors", "room"]),
 "Personagem": (.65, ["solo", "1girl", "1boy", "multiple_boys", "multiple_girls", "portrait", "face"]),
 "Olhos": (.50, ["eye_focus", "eyes", "close-up_eyes"]),
 "Comida": (.50, ["food", "eating"]),
 "Sono": (.60, ["sleeping"]),
 "Música": (.50, ["musical_instrument", "guitar", "piano", "microphone"]),
 "Neve": (.45, ["snow", "snowing"]),
}
with tempfile.TemporaryDirectory() as tmp:
    tmp=pathlib.Path(tmp)
    urllib.request.urlretrieve(BASE+"selected_tags.csv",tmp/"tags.csv")
    urllib.request.urlretrieve(BASE+"model.onnx",tmp/"model.onnx")
    with (tmp/"model.onnx").open("rb") as file:
        assert hashlib.file_digest(file,"sha256").hexdigest()==SHA
    with (tmp/"tags.csv").open(encoding="utf-8-sig",newline="") as file:
        rows=list(csv.DictReader(file))
    general={r["name"]:i for i,r in enumerate(rows) if r["category"]=="0"}
    groups=[]
    for label,(threshold,tags) in GROUPS.items():
        indexes=[general[t] for t in tags if t in general]
        if indexes: groups.append({"label":label,"threshold":threshold,"indexes":indexes})
        else: print("No matching tag; unsupported category:",label)
    assert len(groups)>=24, "Tag vocabulary mismatch"
    assert {"Mãos","Sangue","Choro","Beijo","Fogo"} <= {g["label"] for g in groups}
    sess=ort.InferenceSession(str(tmp/"model.onnx"),providers=["CPUExecutionProvider"])
    inp=sess.get_inputs()[0]
    _,h,w,ch=inp.shape
    assert h==w and ch==3 and isinstance(h,int)
    out=sess.run(None,{inp.name:np.full((1,h,w,3),255,dtype=np.float32)})[0]
    assert out.shape==(1,len(rows)) and np.isfinite(out).all()
    assert out.min()>=0 and out.max()<=1
    asset=pathlib.Path("app/src/main/assets")
    asset.mkdir(parents=True,exist_ok=True)
    (asset/"scene_labels.json").write_text(json.dumps({"url":BASE+"model.onnx","sha256":SHA,"input":inp.name,"size":h,"outputs":len(rows),"groups":groups},ensure_ascii=False),encoding="utf-8")
    print("WD ConvNext v3 inference and category mapping validated:",h,len(rows),len(groups))

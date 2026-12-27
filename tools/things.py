"""Makes app/src/main/assets/things.bin and things.txt from tools/things_names.txt: what each name means to SigLIP 2 B/32-256.
Names are «english|русское;…». «=» for the Russian name: no thing to name; «!» in things.txt: a person, a wall, the floor, nobody asks the price of it.
kinds.bin and kinds.txt hold the same for the places of tools/kinds.txt, «MODE|english», by the same STEP.
Needs torch, open_clip_torch and numpy. The three numbers it prints belong into Things.kt."""
import pathlib
import numpy as np
import open_clip
import torch

ROOT = pathlib.Path(__file__).resolve().parent
ASSETS = ROOT.parent / "app/src/main/assets"
IDLE = {"person", "face", "floor", "wall", "ceiling", "ground", "grass", "sky"}
WORDS = ["a photo of a {}", "This is a photo of {}.", "{}"]

rows = [r.split("|") for r in (ROOT / "things_names.txt").read_text().replace("\n", "").split(";") if r]
names = [r[0] for r in rows]
assert len(set(names)) == len(names)
model, _, _ = open_clip.create_model_and_transforms("ViT-B-32-SigLIP2-256", pretrained="webli")
model.eval()
tokens = open_clip.get_tokenizer("ViT-B-32-SigLIP2-256")
unit = lambda x: torch.nn.functional.normalize(x.float(), dim=-1)
with torch.no_grad():
    told = unit(sum(torch.cat([unit(model.encode_text(tokens([w.format(n) for n in names[i:i + 128]]))) for i in range(0, len(names), 128)]) for w in WORDS))
    scale, bias = model.logit_scale.exp().item(), model.logit_bias.item()
step = told.abs().max().item() / 127
(told / step).round().clamp(-127, 127).to(torch.int8).numpy().tofile(ASSETS / "things.bin")
(ASSETS / "things.txt").write_text("".join(("!" if n in IDLE else ru) + "\n" for n, ru in rows))
kinds = (ROOT / "kinds.txt").read_text().split("\n")
kinds = [k for k in kinds if k]
seen = [k.split("|")[1] for k in kinds]
with torch.no_grad():
    places = unit(sum(unit(model.encode_text(tokens([w.format(n) for n in seen]))) for w in ["{}", "a photo of {}", "This is a photo of {}."]))
(places / step).round().clamp(-127, 127).to(torch.int8).numpy().tofile(ASSETS / "kinds.bin")
(ASSETS / "kinds.txt").write_text("".join(k + "\n" for k in kinds))
print(f"{len(kinds)} places, the longest step {places.abs().max().item() / step:.0f} of 127")
print(f"{len(names)} names, STEP {step:.8f}, SCALE {scale:.3f}, BIAS {bias:.3f}")

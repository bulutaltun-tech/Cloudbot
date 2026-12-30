#!/usr/bin/env python3
"""Strict initial design gate: render components only in CloudUi, colors only in tokens."""
from pathlib import Path
import re, sys
root=Path(__file__).resolve().parents[1]/"app/src/main"
rules=r"\b(?:TextView|Button|EditText|ImageView|LinearLayout|FrameLayout|ScrollView|Dialog|GradientDrawable|RippleDrawable)\s*\(|\b(?:setBackground\w*|setTextColor|setTextSize|setTypeface|setPadding|setColorFilter)\s*\(|\b(?:background|textSize|cornerRadius)\s*=|\bColor\.(?:rgb|argb|parseColor)\s*\(|0x[0-9a-fA-F]{6,8}\b"
errors=[]
for p in root.rglob("*.kt"):
    if p.name in {"CloudUi.kt","CloudTokens.kt"}: continue
    for n,line in enumerate(p.read_text().splitlines(),1):
        if re.search(rules,line) and not line.lstrip().startswith("//"):
            errors.append(f"{p.relative_to(root)}:{n}: {line.strip()}")
for p in (root/"res").rglob("*.xml"):
    if p.name=="cloud_theme.xml" or p.parent.name=="drawable" and p.name.startswith(("ic_","cloudbot_logo")): continue
    if re.search(r"<(?:shape|gradient|style|color)\b|#[0-9a-fA-F]{6,8}\b",p.read_text()):
        errors.append(str(p.relative_to(root)))
if errors:
    print("\n".join(errors)); sys.exit(1)
print("CloudBot tema kapısı: sıfır ihlal.")

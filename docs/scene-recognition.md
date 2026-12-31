# Read-only automatic scene recognition (Build 25 base)

Existing accessibility screenshot, OpenCV and bundled Latin ML Kit pipelines are reused. No game APK, memory, server, network, root or game artwork is accessed. Catalog v12 remains byte-identical.

Open **Nesneleri tara** on the CloudBot panel after starting a Hay Day session. The scan uses one validated screenshot and runs the following evidence channels:
- OpenCV soil-color contour proposals, scale-normalized and constrained to nearby repeat shapes. These are low-confidence field candidates, not verified soil or crop state.
- OCR whole-line exact match against unique Turkish/English catalog aliases. A bounding box locates the text, not the physical machine, crop, animal or product. Ambiguous aliases are not returned.
- Automatically selects a round-robin page of up to four already-installed user references, with five bounded size factors and strict shape and HSV scores. Multiple instances can be reported; overlapping competing identities are withheld. Catalog ID, reference ID, observed label, image bounds, physical display center, similarity score and scale are carried separately. Reference count indicates coverage per scan, not globally scanned objects.

No template is fabricated and no user selection is necessary for OCR or field proposals. Unlabeled individual machine, animal and crop sprites cannot be reliably identified without user examples or a licensed, validated object detector; there is no pretrained game-specific classifier in this build. The 55/100 and 80/100 evidence scores denote heuristic and exact-label evidence respectively, not measured accuracy. Reference scores are the lower of shape and color similarity. All results remain diagnostic and cannot trigger actions, stock updates or alter existing manually confirmed rules.

Both engines copy the borrowed pixels before returning, use bounded output and retain no screenshot. Package/window/session changes invalidate delivery; timeout reports unavailable and holds the analysis gate until the workers finish. Existing OpenCV sample and numeric OCR diagnostics remain available, and the existing black/gold theme is reused.

JVM tests cover alias ambiguity, mapping, repeated-field candidates, scale and reference paging, duplicate and conflict rejection. Native OpenCV/ML Kit accuracy, field thresholds, runtime and camera zoom still require real RedMagic 10 Pro samples.

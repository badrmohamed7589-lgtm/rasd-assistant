#!/usr/bin/env bash
# fetch-models.sh — تنزيل موديلات whisper والتحقق من بصمتها قبل البناء.
#
# الاستخدام:
#   scripts/fetch-models.sh              # تنزيل + تحقق صارم من models.lock.json
#   PIN_MODELS=1 scripts/fetch-models.sh # وضع التثبيت: تنزيل + حساب البصمة والحجم
#                                        # وإخراج models.lock.pinned.json
#
# القاعدة: إن كانت بصمة أي موديل غير مثبّتة في models.lock.json (ليست 64 حرف hex)
# يفشل السكربت فورًا قبل تنزيل أي بايت، إلا في وضع التثبيت الصريح PIN_MODELS=1.
# وضع التثبيت لا يعدّل models.lock.json بنفسه؛ يُخرج ملفًا منفصلًا يراجعه المسؤول
# وينسخ قيمه يدويًا ويلتزم بها، حتى لا تُثبّت بصمة لم يرها إنسان.
set -euo pipefail

cd "$(dirname "$0")/.."
LOCK="models.lock.json"
PINNED_OUT="models.lock.pinned.json"
PIN_MODELS="${PIN_MODELS:-0}"

command -v python3 >/dev/null || { echo "خطأ: python3 مطلوب لقراءة $LOCK" >&2; exit 1; }
command -v curl >/dev/null || { echo "خطأ: curl مطلوب" >&2; exit 1; }

# طباعة سطر لكل موديل: id|url|sha256|size_bytes|destination
read_models() {
  python3 - "$LOCK" <<'PY'
import json, sys
with open(sys.argv[1], encoding="utf-8") as f:
    lock = json.load(f)
for m in lock["models"]:
    size = m.get("size_bytes")
    print("|".join([m["id"], m["url"], str(m["sha256"]),
                    "" if size is None else str(size), m["destination"]]))
PY
}

is_pinned() { [[ "$1" =~ ^[0-9a-fA-F]{64}$ ]]; }

# 1) فحص التثبيت قبل أي تنزيل (فشل سريع ورخيص).
MODELS="$(read_models)"
UNPINNED=0
while IFS='|' read -r id url sha size dest; do
  [ -n "$id" ] || continue
  if ! is_pinned "$sha"; then
    echo "بصمة غير مثبّتة: $id (القيمة الحالية: $sha)"
    UNPINNED=1
  fi
done <<< "$MODELS"

if [ "$UNPINNED" = "1" ] && [ "$PIN_MODELS" != "1" ]; then
  cat >&2 <<'MSG'
خطأ: بصمات الموديلات غير مثبّتة في models.lock.json، والبناء ممنوع قبل التثبيت.
الحل: شغّل الـworkflow يدويًا من GitHub Actions مع pin_models=true مرة واحدة،
ثم انسخ البصمات والأحجام من artifact ‏models.lock.pinned.json إلى models.lock.json
والتزم بها. بعدها سيتحقق كل بناء من البصمة قبل أن يبدأ.
MSG
  exit 1
fi

# 2) التنزيل والتحقق (أو الحساب في وضع التثبيت).
PINNED_JSON='{"models": []}'
while IFS='|' read -r id url sha size dest; do
  [ -n "$id" ] || continue
  mkdir -p "$(dirname "$dest")"
  echo "تنزيل $id من $url"
  # تنزيل إلى ملف مؤقت ثم نقل ذرّي، حتى لا يبقى ملف ناقص يبدو صالحًا عند فشل الشبكة.
  curl -fL --retry 3 --retry-delay 5 -o "$dest.part" "$url"
  mv "$dest.part" "$dest"

  ACTUAL_SHA="$(sha256sum "$dest" | awk '{print $1}')"
  ACTUAL_SIZE="$(stat -c%s "$dest")"
  echo "$id: الحجم الفعلي $ACTUAL_SIZE بايت، SHA256 = $ACTUAL_SHA"

  if [ "$PIN_MODELS" = "1" ]; then
    PINNED_JSON="$(python3 - "$PINNED_JSON" "$id" "$ACTUAL_SHA" "$ACTUAL_SIZE" <<'PY'
import json, sys
data = json.loads(sys.argv[1])
data["models"].append({"id": sys.argv[2], "sha256": sys.argv[3],
                       "size_bytes": int(sys.argv[4])})
print(json.dumps(data, ensure_ascii=False, indent=2))
PY
)"
  else
    if [ "$ACTUAL_SHA" != "$(echo "$sha" | tr '[:upper:]' '[:lower:]')" ]; then
      echo "خطأ قاتل: بصمة $id لا تطابق models.lock.json" >&2
      echo "  المتوقعة: $sha" >&2
      echo "  الفعلية:  $ACTUAL_SHA" >&2
      rm -f "$dest"
      exit 1
    fi
    if [ -n "$size" ] && [ "$ACTUAL_SIZE" != "$size" ]; then
      echo "خطأ قاتل: حجم $id الفعلي $ACTUAL_SIZE لا يطابق المثبّت $size" >&2
      rm -f "$dest"
      exit 1
    fi
    echo "$id: البصمة والحجم مطابقان ✓"
  fi
done <<< "$MODELS"

if [ "$PIN_MODELS" = "1" ]; then
  printf '%s\n' "$PINNED_JSON" > "$PINNED_OUT"
  echo "وضع التثبيت: كُتب $PINNED_OUT — انسخ قيمه إلى models.lock.json والتزم بها قبل أي إصدار."
fi

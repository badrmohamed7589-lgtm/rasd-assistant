#!/bin/sh
# غلاف Gradle: النسخة الحقيقية (gradle-wrapper.jar) تُولَّد في CI بأمر
# `gradle wrapper --gradle-version 8.11.1` قبل أي بناء (انظر build.yml)،
# لأن بيئة التطوير المحلية بلا Java/Gradle فلا يمكن توليد الجار هنا.
# إن وُجد الجار بجانب هذا السكربت يُستخدم، وإلا يُفوَّض إلى gradle على PATH.
set -e
DIR="$(cd "$(dirname "$0")" && pwd)"
if [ -f "$DIR/gradle/wrapper/gradle-wrapper.jar" ]; then
    exec java -jar "$DIR/gradle/wrapper/gradle-wrapper.jar" "$@"
elif command -v gradle >/dev/null 2>&1; then
    exec gradle "$@"
else
    echo "خطأ: لا gradle-wrapper.jar ولا gradle على PATH. ثبّت Gradle 8.11.1 أو شغّل البناء في CI." >&2
    exit 1
fi

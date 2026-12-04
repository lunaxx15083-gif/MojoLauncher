#!/usr/bin/env python3
"""Подключает экран «Контент сборки» (моды, текстуры, шейдеры) к форку.

Запуск из корня репозитория:  python apply_content_browser.py .
Безопасен к повторному запуску. Если не находит место, пишет, что поправить вручную.
"""
import re
import sys
from pathlib import Path

root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
main = root / "app_pojavlauncher" / "src" / "main"
ok, failed = [], []


def edit(path, fn, label):
    p = main / path
    if not p.exists():
        failed.append(f"{label}: файл не найден ({path})")
        return
    text = p.read_text(encoding="utf-8")
    new = fn(text)
    if new is None:
        failed.append(f"{label}: не нашёл место для вставки, правь вручную")
    elif new == text:
        ok.append(f"{label}: уже сделано")
    else:
        p.write_text(new, encoding="utf-8")
        ok.append(f"{label}: готово")


# 1. Регистрируем экран в манифесте
def manifest(text):
    if "ContentBrowserActivity" in text:
        return text
    i = text.rfind("</application>")
    if i == -1:
        return None
    block = ('    <activity\n'
             '        android:name="net.kdt.pojavlaunch.content.ContentBrowserActivity"\n'
             '        android:exported="false"\n'
             '        android:theme="@android:style/Theme.DeviceDefault.NoActionBar" />\n\n    ')
    return text[:i] + block + text[i:]


edit("AndroidManifest.xml", manifest, "Манифест (регистрация экрана)")


# 2. Кнопка в настройках сборки
def editor(text):
    if "ContentButton.attach" in text:
        return text
    m = re.search(r'^([ \t]*)mSaveButton\s*=\s*view\.findViewById\(R\.id\.vprof_editor_save_button\);[ \t]*\n', text, re.M)
    if not m:
        return None
    line = f"{m.group(1)}net.kdt.pojavlaunch.content.ContentButton.attach(mSaveButton);\n"
    return text[:m.end()] + line + text[m.end():]


edit("java/net/kdt/pojavlaunch/fragments/InstanceEditorFragment.java", editor, "Настройки сборки (кнопка «Контент»)")

print("\n".join("[ok] " + s for s in ok))
print("\n".join("[!!] " + s for s in failed))
sys.exit(1 if failed else 0)

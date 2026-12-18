"""Deriva a configuração do Recognitor do google_checks.xml: sem regras puramente cosméticas, linha até 120."""
import re
import sys

REMOVER = ("Indentation", "CustomImportOrder", "JavadocParagraph", "MissingJavadocMethod", "MissingJavadocType",
           "MissingJavadocPackage")

xml = sys.stdin.read()
for modulo in REMOVER:
    # módulo com corpo ou vazio
    xml = re.sub(r'\s*<module name="%s"\s*>.*?</module>' % modulo, "", xml, flags=re.S)
    xml = re.sub(r'\s*<module name="%s"\s*/>' % modulo, "", xml)
xml = re.sub(r'(<module name="LineLength"[^>]*>.*?<property name="max" value=")\d+(")', r"\g<1>120\2", xml,
             flags=re.S)
if "LineLength" not in xml or 'value="120"' not in xml:
    sys.exit("não achei o LineLength no google_checks.xml")
sys.stdout.write(xml)

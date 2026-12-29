"""Select the D10 channel on top of the shared update provider."""
import json,os,sys
from pathlib import Path
from xml.etree import ElementTree as ET
root=Path(sys.argv[1])
a='{http://schemas.android.com/apk/res/android}'
ET.register_namespace('android',a[1:-1])
doc=ET.parse(root/'android/AndroidManifest.xml')
m=doc.getroot()
diag=os.environ.get('D10_TOUCH_DIAG','1')=='1'
version=json.loads(Path(__file__).with_name('test.json' if diag else 'release.json').read_text())
if not diag:
    assert str(version['versionCode'])==m.get(a+'versionCode') and version['versionName']==m.get(a+'versionName')
assert ('-test' in version['versionName'])==diag
m.set(a+'versionCode',str(version['versionCode']))
m.set(a+'versionName',version['versionName'])
app=m.find('application')
app.find('activity').set(a+'screenOrientation','portrait')
app.set(a+'debuggable','true' if diag else 'false')
if not diag:
    for activity in app.findall('activity'):
        if activity.get(a+'name')=='.BootReport': app.remove(activity)
doc.write(root/'AndroidManifest.xml',encoding='utf-8')

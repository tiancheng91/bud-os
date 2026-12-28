"""Keep the generic build and its permissions untouched."""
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
assert version['versionCode']>=int(m.get(a+'versionCode'))
assert ('-test' in version['versionName'])==diag
m.set(a+'versionCode',str(version['versionCode']))
m.set(a+'versionName',version['versionName'])
m.insert(1,ET.Element('uses-permission',{a+'name':'android.permission.REQUEST_INSTALL_PACKAGES'}))
app=m.find('application')
app.find('activity').set(a+'screenOrientation','portrait')
if not diag:
    app.set(a+'debuggable','false')
    for activity in app.findall('activity'):
        if activity.get(a+'name')=='.BootReport': app.remove(activity)
ET.SubElement(app,'provider',{a+'name':'.ui.parent.UpdateProvider',a+'authorities':'net.appsvc.bud.updates',a+'exported':'false',a+'grantUriPermissions':'true'})
doc.write(root/'AndroidManifest.xml',encoding='utf-8')

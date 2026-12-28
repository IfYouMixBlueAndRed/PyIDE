# Sets the app's name and icon in AndroidManifest.xml (safe to run again)
import pathlib, re
m = pathlib.Path(__file__).resolve().parent / 'AndroidManifest.xml'
s = m.read_text(encoding='utf-8')
s = re.sub(r'android:label="[^"]*"', 'android:label="MPyIDE"', s)
s = re.sub(r'android:(icon|roundIcon)="[^"]*"', r'android:\1="@mipmap/ic_mpyide"', s)
if 'android:icon=' not in s:
    s = s.replace('<application', '<application android:icon="@mipmap/ic_mpyide"', 1)
if 'android:label=' not in s:
    s = s.replace('<application', '<application android:label="MPyIDE"', 1)
m.write_text(s, encoding='utf-8')

# Permissions and service that keep running code alive in the background
s = m.read_text(encoding='utf-8')
for p in ('FOREGROUND_SERVICE', 'FOREGROUND_SERVICE_SPECIAL_USE', 'POST_NOTIFICATIONS'):
    if 'android.permission.' + p + '"' not in s:
        s = s.replace('<application', '<uses-permission android:name="android.permission.%s"/>\n    <application' % p, 1)
if 'KeepAliveService' not in s:
    s = s.replace('</application>', '    <service android:name="com.pyide.app.KeepAliveService" android:exported="false" android:foregroundServiceType="specialUse"/>\n    </application>', 1)
m.write_text(s, encoding='utf-8')

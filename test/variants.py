import re, shutil, subprocess
M='app/src/main/java/com/alnoor/downloader/'
def build(name, f=None, a=None, b=None):
    if f:
        s=open(f).read(); assert a in s, (name, a); open(f,'w').write(s.replace(a,b,1))
    subprocess.run('gradle --no-daemon -q -PtestAbi assembleRelease', shell=True, check=True)
    shutil.copy('app/build/outputs/apk/release/app-x86_64-release.apk','/tmp/%s.apk'%name)
    subprocess.run(['git','checkout','--',f or '.'])
build('new')
build('nobackground', M+'MainActivity.java', 'YtDl.refreshInBackground(getApplicationContext());', '')
build('oldtheme', 'app/src/main/AndroidManifest.xml', '@style/Start', '@android:style/Theme.Material.Light.NoActionBar')
build('emptyhome', M+'MainActivity.java', 'else {', 'else if (screen == HOME) content.addView(new View(this));\n        else {')
build('noheader', M+'MainActivity.java', 'logo.setImageResource(R.drawable.logo);', '')

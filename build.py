# LEGACY fallback (pre-v0.7.0 manual pipeline, version 0.6.0/22).
# Since v0.7.0 the release build is Gradle (see app/build.gradle.kts):
# this script cannot bundle the ML Kit OCR native libraries and will
# not compile the OCR sources. Kept for reference/emergency only.
import os, subprocess, zipfile, shutil, glob
HOME=os.path.expanduser('~'); PROJ=f'{HOME}/workspace/xscanner-for-mobile'
SDK=f'{HOME}/workspace/tools/android-sdk'; BT=f'{SDK}/build-tools/35.0.0'
JAVA_HOME=f'{HOME}/workspace/tools/jdk-17.0.21.1+2'
env=dict(os.environ, JAVA_HOME=JAVA_HOME, PATH=JAVA_HOME+'/bin:'+os.environ['PATH'])
def run(cmd):
    print('+',' '.join(cmd[:5]))
    r=subprocess.run(cmd,env=env,capture_output=True,text=True)
    if r.returncode!=0: print(r.stdout[-4000:]); print(r.stderr[-4000:]); raise SystemExit('FAILED '+cmd[0])
    return r
B=f'{PROJ}/build/app'
if os.path.exists(B): shutil.rmtree(B)
os.makedirs(B+'/classes'); os.makedirs(B+'/gen')
run([BT+'/aapt2','compile','--dir',PROJ+'/app/src/main/res','-o',B+'/res.zip'])
run([BT+'/aapt2','link','-o',B+'/linked.apk','-I',SDK+'/platforms/android-35/android.jar',
     '--manifest',PROJ+'/app/src/main/AndroidManifest.xml','--java',B+'/gen',
     '--min-sdk-version','28','--target-sdk-version','35','--version-code','22','--version-name','0.6.0',B+'/res.zip'])
run([JAVA_HOME+'/bin/javac','-classpath',SDK+'/platforms/android-35/android.jar','-d',B+'/classes',
     B+'/gen/com/bishalaryal/xscanner/R.java'])
kt=glob.glob(PROJ+'/app/src/main/kotlin/**/*.kt',recursive=True)
run([HOME+'/workspace/tools/kotlinc/bin/kotlinc','-classpath',SDK+'/platforms/android-35/android.jar:'+B+'/classes:'+HOME+'/workspace/tools/kotlinc/lib/kotlin-stdlib.jar',
     '-d',B+'/classes','-jvm-target','17']+kt)
classes=glob.glob(B+'/classes/**/*.class',recursive=True)
run([BT+'/d8','--release','--min-api','28','--lib',SDK+'/platforms/android-35/android.jar','--output',B]+classes+[HOME+'/workspace/tools/kotlinc/lib/kotlin-stdlib.jar'])
with zipfile.ZipFile(B+'/linked.apk') as zin, zipfile.ZipFile(B+'/unsigned.apk','w') as zout:
    for item in zin.infolist():
        data=zin.read(item.filename)
        ct=zipfile.ZIP_STORED if item.filename=='resources.arsc' else zipfile.ZIP_DEFLATED
        zout.writestr(zipfile.ZipInfo(item.filename),data,compress_type=ct)
    zout.write(B+'/classes.dex','classes.dex',compress_type=zipfile.ZIP_DEFLATED)
print('STORED resources.arsc OK')
run([BT+'/zipalign','-f','-p','4',B+'/unsigned.apk',B+'/aligned.apk'])
props={}
for line in open(PROJ+'/keys/key.properties'):
    if '=' in line: k,v=line.strip().split('=',1); props[k]=v
out=HOME+'/workspace/XscannerForMobile-v0.6.0.apk'
run([BT+'/apksigner','sign','--ks',PROJ+'/keys/xscanner-release.jks','--ks-key-alias',props['keyAlias'],
     '--ks-pass','pass:'+props['storePassword'],'--key-pass','pass:'+props['keyPassword'],
     '--v1-signing-enabled','true','--v2-signing-enabled','true','--out',out,B+'/aligned.apk'])
print(run([BT+'/apksigner','verify','--verbose',out]).stdout)
run([BT+'/zipalign','-c','-p','4',out])
print(run([BT+'/aapt','dump','badging',out]).stdout)
print(run([BT+'/aapt','dump','permissions',out]).stdout)
print('APK:',out,os.path.getsize(out),'bytes')

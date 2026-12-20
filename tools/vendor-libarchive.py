"""Build upstream Java bindings against our SDK; retain verified upstream 64-bit JNI binaries.

Upstream 1.1.7's AAR declares compileSdk37.2. Its three Java bindings only use
Android's API21 Os methods; compiling those unchanged against36 validates the
actual API surface instead of editing/bypassing the AAR metadata check.
"""
from pathlib import Path
import hashlib,json,zipfile,urllib.request,struct
root=Path(__file__).resolve().parents[1]
version='1.1.7'
sha1='185b83659fcdef1a22d0d643766e47cedd32531a'
cache=Path.home()/'.gradle/caches/modules-2/files-2.1/me.zhanghai.android.libarchive/library'/version
files=list(cache.rglob('*.aar'))
if files: content=files[0].read_bytes()
else: content=urllib.request.urlopen(f'https://repo.maven.apache.org/maven2/me/zhanghai/android/libarchive/library/{version}/library-{version}.aar',timeout=60).read()
assert hashlib.sha1(content).hexdigest()==sha1
import io
archive=zipfile.ZipFile(io.BytesIO(content))
java=root/'app/src/main/java/me/zhanghai/android/libarchive';java.mkdir(parents=True,exist_ok=True)
records=[]
for name in ['Archive.java','ArchiveEntry.java','ArchiveException.java']:
    url=f'https://raw.githubusercontent.com/zhanghai/libarchive-android/v{version}/library/src/main/java/me/zhanghai/android/libarchive/{name}'
    data=urllib.request.urlopen(url,timeout=40).read();(java/name).write_bytes(data);records.append({'file':name,'url':url,'sha256':hashlib.sha256(data).hexdigest()})
for abi in ['arm64-v8a','x86_64']:
    data=archive.read(f'jni/{abi}/libarchive-jni.so')
    assert data[:5]==b'\x7fELF\x02'
    phoff=struct.unpack_from('<Q',data,32)[0];entsize,count=struct.unpack_from('<HH',data,54)
    aligns=[struct.unpack_from('<Q',data,phoff+i*entsize+48)[0] for i in range(count) if struct.unpack_from('<I',data,phoff+i*entsize)[0]==1]
    assert min(aligns)>=16384,aligns
    destination=root/'app/src/main/jniLibs'/abi/'libarchive-jni.so';destination.parent.mkdir(parents=True,exist_ok=True);destination.write_bytes(data)
    records.append({'file':str(destination.relative_to(root)).replace('\\','/'),'sha256':hashlib.sha256(data).hexdigest(),'elfLoadAlignments':aligns})
notice=root/'third-party/libarchive';notice.mkdir(parents=True,exist_ok=True)
(notice/'provenance.json').write_text(json.dumps({'version':version,'originalAarSha1':sha1,'originalAarSha256':hashlib.sha256(content).hexdigest(),'modification':'Unmodified upstream Java bindings compiled against SDK36; unchanged upstream ARM64 and x86_64 JNI; unused32-bit ABIs omitted.','files':records},ensure_ascii=False,indent=2),'utf-8')
print(json.dumps({'javaFiles':3,'nativeLibraries':2,'16KB':True}))

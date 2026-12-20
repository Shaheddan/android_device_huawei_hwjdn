#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Run on a Linux host with python3 and g++. Only an anonymous file is opened."""
import os,subprocess,struct,zlib,tempfile,uuid
from pathlib import Path as P
if not __debug__:
    raise SystemExit("Run without -O so validation remains enabled")
S=512
N=30777344
last=N-1
# Type GUIDs are public partition types in on-disk byte order.
# Generate all disk and unique partition GUIDs at runtime.
parts=[
    ("sbl1", "2cbaa0deddcb0548b4f9f428251c3e98", 34, 1024, 0),
    ("hyp", "89a6a6e18d0cc64cb4e855a4320fbd8a", 1058, 1024, 0),
    ("sec", "c36a3e3015af544c9e9bd9a8fbecf401", 8192, 64, 1152921504606846976),
    ("DDR", "9cc1a0206a28fa429ce7f64c3226a794", 8256, 64, 1152921504606846976),
    ("rpm", "93f78d0912d73d419d4e89d711772228", 16384, 1024, 0),
    ("tz", "7faa53a0b8401c4bba082f68ac71a4f4", 17408, 1024, 0),
    ("aboot", "cdfd0f40e022e7479a23f16ed9382388", 18432, 10112, 0),
    ("pad", "29fc2826e6ebe44cb778d145eb3d579a", 28544, 2048, 0),
    ("oeminfo", "f08dbbb03d94354781a82b39d7bc6959", 30592, 131072, 0),
    ("misc", "ac2fddc3bbd3044f98dc07ac1cbd62d3", 161664, 8192, 0),
    ("modemst1", "afadbeebc9223be38f5d0e81686a68cb", 169856, 8192, 0),
    ("modemst2", "1f8b280ac9223be38f5d0e81686a68cb", 178048, 8192, 0),
    ("fsg", "e2f88f63c9223be38f5d0e81686a68cb", 188416, 8192, 1152921504606846976),
    ("modem", "4b613310dc481540800a212e6a4a9713", 196608, 409600, 1152921504606846976),
    ("fsc", "160ab957c9223be38f5d0e81686a68cb", 606208, 2, 0),
    ("ssd", "42e7862c5e74dd4fbfd8b6a7ac638772", 606210, 16, 0),
    ("log", "d447de5c3217124d8215921cbbf92cb0", 606226, 131072, 0),
    ("persist", "cabeb07f7a215d4cb7c3e44440044d68", 745472, 131072, 1152921504606846976),
    ("boot", "a7e1d047e21590439d57015afb6534f3", 876544, 131072, 1152921504606846976),
    ("recovery", "867f112085e95743b9ee374bc1d8487d", 1007616, 131072, 1152921504606846976),
    ("erecovery", "75e29ed09dfbf846bf23c001d3dda71f", 1138688, 131072, 1152921504606846976),
    ("cache", "c75a1f4881744146b924d902c883bbc1", 1269760, 524288, 1152921504606846976),
    ("cust", "0243f4d4a387c343b55f6957256de64e", 1794048, 1048576, 0),
    ("system", "14423edd05535942973ddc182b5dfe33", 2842624, 5767168, 1152921504606846976),
    ("config", "fcef48f5c3654447bd3a22f65b0d17ff", 8609792, 1024, 0),
    ("userdata", "a2a0d0ebe5b9334487c068b6b72699c7", 8617984, 22159327, 1152921504606846976),
]
A=bytearray(3584)
for i,(name,typ,start,length,attr) in enumerate(parts):
    struct.pack_into('<16s16sQQQ72s',A,i*128,bytes.fromhex(typ),uuid.uuid4().bytes_le,
                     start,start+length-1,attr,name.encode('utf-16le'))
disk_id=uuid.uuid4().bytes_le
def new_header(mine,peer,array):
    h=bytearray(S)
    struct.pack_into('<8sIIIIQQQQ16sQIII',h,0,b'EFI PART',65536,92,0,0,
                     mine,peer,34,N-34,disk_id,array,28,128,0)
    return h
config=os.urandom(524288)
def put(f,lba,b):
 f.seek(lba*S);f.write(b)
def get(f,lba,num=1):
 f.seek(lba*S);return f.read(S*num)
def header(h,a):
 b=bytearray(h);struct.pack_into('<I',b,88,zlib.crc32(a));b[16:20]=bytes(4)
 struct.pack_into('<I',b,16,zlib.crc32(b[:92]));return b
H=header(new_header(1,last,2),A)
B=header(new_header(last,1,N-33),A)
def run(f,op='inspect',n=0):
 f.flush()
 return subprocess.check_output([exe,str(f.fileno()),op,str(n)],pass_fds=(f.fileno(),),text=True).strip()
def layout(f,a=A):
 f.truncate(0);f.truncate(N*S)
 put(f,1,header(H,a));put(f,2,a);put(f,N-33,a);put(f,last,header(B,a));put(f,8609792,config)
def guards(f):
 return [get(f,0,1),get(f,9,25),get(f,34),get(f,1269760),get(f,1794048),get(f,2842624),get(f,8609792,1024),get(f,13328383),get(f,13329408),get(f,13336576),get(f,N-34),get(f,N-26,25)]
def state(f):
 return guards(f)+[get(f,1,8),get(f,N-33,33),get(f,13328384,1024)]
src=P(__file__).resolve().parent
with tempfile.TemporaryDirectory() as work, tempfile.TemporaryFile(buffering=0) as f:
 exe=P(work)/'jdn_file_test'
 subprocess.run(['g++','-std=c++17','-Wall','-Wextra','-Werror','-DJDN_FILE_TEST',
                 '-I',src.parent,src/'file_test.cpp',src.parent/'jdn_layout.cpp',
                 '-Wl,--wrap=pwrite64','-o',exe],check=True)
 layout(f)
 assert get(f,1)==H and get(f,last)==B
 for l in [0,9,33,34,1269760,1794048,2842624,13328383,13329408,13336576,N-34,N-26,N-2]:put(f,l,os.urandom(S))
 old=state(f);assert run(f)=='stock' and old==state(f)
 assert run(f,'apply')=='migrated 5'
 assert guards(f)==old[:12]
 assert get(f,13328384,1024)==config
 new=bytearray(A)
 for i,start,length in [(24,2842624,10485760),(25,13328384,1024),(26,13336576,17440735)]:
  struct.pack_into('<QQ',new,(i-1)*128+32,start,start+length-1)
 assert get(f,2,7)==get(f,N-33,7)==new
 assert get(f,1)==header(H,new) and get(f,last)==header(B,new)
 after=state(f)
 assert run(f)=='expanded' and run(f,'apply')=='refused 0' and after==state(f)
 print('PASS 15.76 GB sparse eMMC, both CRCs, padding, all GUIDs and attributes, synthetic config, second run')
 for pos in [1,2,N-33,last]:
  layout(f);put(f,pos,bytes(S));orig=state(f)
  assert run(f)=='unknown' and run(f,'apply')=='refused 0' and orig==state(f)
 for idx in [0,32,56,128*22+40,128*24+32,128*26]:
  bad=bytearray(A);bad[idx]^=8;layout(f,bad);orig=state(f)
  assert run(f)=='unknown' and run(f,'apply')=='refused 0' and orig==state(f)
 layout(f);f.truncate((N-1)*S)
 assert run(f)=='unknown' and run(f,'apply')=='refused 0'
 print('PASS 11 corrupt or unexpected input cases refused before writing')
 for i in range(1,6):
  layout(f)
  assert run(f,'apply',i)=='refused '+str(i)
  good=[get(f,1)==H and get(f,2,7)==A,get(f,last)==header(B,new) and get(f,N-33,7)==new]
  assert any(good)
  assert get(f,8609792,1024)==config
  if i>1: assert get(f,13328384,1024)==config
  if i>=3:assert run(f)=='unknown'
 print('PASS injected failures before each of five writes, at least one valid GPT copy retained')

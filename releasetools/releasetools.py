# Copyright (C) 2016 The CyanogenMod Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

import re
import struct

def FullOTA_Assertions(info):
  CheckBootImage(info)
  AddTrustZoneAssertion(info, info.input_zip)

# The legacy updater runs this before backup tools or any system block writes.
# Recovery handles the confirmation itself, so no standalone write command
# exists in the update script.
def FullOTA_InstallBegin(info):
  info.script.AppendExtra('assert(hwjdn.prepare_layout("full") == "ready");')

def IncrementalOTA_Assertions(info):
  AddTrustZoneAssertion(info, info.input_zip)
  info.script.AppendExtra('assert(hwjdn.prepare_layout("incremental") == "ready");')

# The tablet's bootloader reads the device tree from the old Qualcomm field of boot.img and can't
# start a kernel without it. The build only fills that field with the build/make and mkbootimg
# patches from patches/lineage-23.2, so stop here instead of making a zip that doesn't boot.
def CheckBootImage(info):
  # Not at the top: the release tools ignore this whole file when an import fails.
  import common
  boot = common.GetBootableImage("boot.img", "boot.img", info.input_tmp, "BOOT").data
  kernel, _, ramdisk, _, second, _, _, page, dt = struct.unpack_from("<9I", boot, 8)
  pages = 1 + sum((size + page - 1) // page for size in (kernel, ramdisk, second))
  if dt < 12 or boot[pages * page:pages * page + 4] != b"QCDT":
    raise common.ExternalError(
        "boot.img has no device tree, the tablet can't boot it. Are the patches in "
        "device/huawei/hwjdn/patches applied?")
  print("boot.img: device tree with %d entries, %d bytes" %
        (struct.unpack_from("<I", boot, pages * page + 8)[0], dt))

def AddTrustZoneAssertion(info, input_zip):
  android_info = info.input_zip.read("OTA/android-info.txt").decode("utf-8")
  m = re.search(r'require\s+version-trustzone\s*=\s*(\S+)', android_info)
  if m:
    versions = m.group(1).split('|')
    if len(versions) and '*' not in versions:
      cmd = 'assert(hwjdn.verify_trustzone(' + ','.join(['"%s"' % tz for tz in versions]) + ') == "1");'
      info.script.AppendExtra(cmd)

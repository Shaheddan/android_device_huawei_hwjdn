# Huawei MediaPad T2 8.0 Pro (hwjdn) • LineageOS 23.2

Android 16 QPR2 development branch. The current installer accepts JDN-L01 only.
The device, kernel and vendor bases are the December LineageOS 22.2 builds
at `b023c43`, `2a2eb5a` and `6d661c6`. The vendor blobs are unchanged.

## Current status

**LineageOS 23.2 runs on the tablet.** On 2 January 2027 the first full build
was installed on a JDN-L01. It booted right away, everything works and no bugs
have shown up so far. JDN-W09 and JDN-AL00 are still untested, and the
installer rejects them.

Everything from the Honor 5X (kiwi) build is in here too, including the fix for
the battery drain after using the hotspot. The Wi-Fi chip going back to sleep
was measured on kiwi, not on the tablet. Both use the same driver.

The Android 15 version is on the
[22.2 branch](https://github.com/Shaheddan/android_device_huawei_hwjdn/tree/lineage-22.2).

## First installation and data loss

**The first 23.2 installation erases the internal storage.** It makes the system
partition bigger and userdata smaller. So far this has been done on one tablet,
a JDN-L01, where it worked. Don't install it while the only copy of your files
is on the tablet.
The other models still build their own DTBs, but need their own layout checks
before installation. The JDN touch driver lacks kiwi's glove and wake nodes.

A full package on the original layout asks for a fresh Volume Up press.
This **erases apps and internal storage**. Volume Down or 60 seconds without
confirmation cancels the installation. Back up files off the tablet first.
Keep power connected. The migration requires recovery, an external microSD
or ADB sideload, a working mke2fs and exclusive access to p24 through p26.
It rejects an unknown map, an incremental migration or an automatic retry.
The smaller data partition will not fit a full-size raw backup of the old one.

| Partition | Original sectors (start, length) | New sectors (start, length) |
| --- | --- | --- |
| p24 system | 2842624, 5767168 | 2842624, 10485760 |
| p25 config | 8609792, 1024 | 13328384, 1024 |
| p26 userdata | 8617984, 22159327 | 13336576, 17440735 |

The installer copies and checks config before switching the backup and primary
GPTs. The 25-sector gaps after the arrays are preserved. Cache, cust and
partitions 1 through 21 stay in place. The system partition grows to 5 GiB
and userdata becomes 8.32 GiB. Formatting is restricted to the confirmed
transition. A recognized expanded layout never triggers another migration.

An interrupted write can leave the copies inconsistent. If installation fails
after the prompt, stay in recovery and verify both GPTs and the live mapping
before any further write. Never restore the old GPT over the new layout or
flash the Honor 5X installer. A partition table backup does not restore data.

## Android 16 changes

- Kernel: kiwi's 23.2 changes on top of the JDN tree, up to `2582863e`. New
  eBPF and arm64 JIT support, display fixes, KernelSU-Next with manual hooks
  (needs manager 3.5.0, older ones refuse this kernel),
  `MADV_WIPEONFORK`, version 30 SELinux policies, labels for tracefs, a hotspot
  that can be switched on more than once and lets the Wi-Fi chip sleep again
  afterwards, and the kernfs fix that keeps a failed sysfs write from advancing
  the file offset.
- Boot: `/metadata` is a tmpfs, since there is no such partition and Android 16
  keeps its feature flags there. cgroups, the linker config for devices without
  Treble and the BPF loader go back to what a 3.10 kernel can do.
- Boot image: LineageOS dropped the code that puts a Qualcomm dt.img into
  boot.img. Two patches bring it back, and the build stops if boot.img has no
  device tree.
- Data folders of the vendor daemons are made from /system
  (`init.hwjdn.data.rc`); vendor init may not do it anymore.
- Switched the power, vendor init and WCNSS options to Soong, moved the
  vibrator to the legacy AIDL service and removed the retired OMX audio
  encoder modules. The tablet retains its radio, panel, power and camera setup.
- JdnParts uses the Android 16 performance and battery pages. It keeps the
  JDN 4650 mAh fuel gauge value, charge history and bypass listener.
  Extreme Charging defers background jobs on wired power below 50%.
  The Quick Settings tile and lock screen show its state. The shared Settings
  app reads the Battery summary through a provider alias.
- The optional lock screen styles switch uses CaveArt, Vector and NeoZygisk
  from the shared kiwi device tree. This requires KernelSU-Next and a restart.
  Enabling it installs privileged modules that modify System UI. The page asks
  for the KernelSU-Next manager first when that is missing. The CaveArt icon is
  hidden while the switch is off.
- Settings → Display → Blur effects turns blur on. It is off on a new install.
- Platform patches: 72 in 25 projects, in `patches/lineage-23.2/`. 71 are kiwi's
  own set, file for file, so one checkout can build both. The last one,
  `packages/modules/Connectivity` 0005, is the tablet's: two of the BPF patches
  check the device name, and without it the BPF loader fails on the tablet.
  What each patch is for is written up in kiwi's
  [patches/README.md](https://github.com/Shaheddan/android_device_huawei_kiwi/blob/lineage-23.2/patches/README.md).
  Several of them carry kiwi in a name (`kiwi_netd`, `kiwi_core_*` labels,
  `vendor.kiwi.perf.*`). Those are shared on purpose, don't rename them here.

## Device specifications

| Feature  | Specification                     |
| :------- | :-------------------------------- |
| SoC      | Qualcomm MSM8939v2 Snapdragon 616   |
| CPU      | 4x 1.5 GHz ARM Cortex-A53, 4x 1.2 GHz ARM Cortex-A53, Cores: 8 (1.7 / 1.36 GHz with Overclock 2) |
| GPU      | Qualcomm Adreno 405, 550 MHz                        |
| Memory   | 2 GB, 800 MHz                        |
| Display  | 8 in, IPS, 1920 x 1200 pixels, 24 bit                |
| Storage  | 16 GB (microSD, microSDHC, microSDXC support)           |
| Battery  | 4800 mAh, Li-Polymer                          |
| Kernel   | 3.10 (arm64, non-Treble)          |

## Device tree variants

| Model | Board ID | Status |
| :---- | :------- | :----- |
| JDN-L01 (LTE) | `0x1f94` | Developer's unit |
| JDN-W09 (Wi-Fi) | `0x1f92` | Own DTB and `init` entry; not yet tested on a W09 |
| JDN-AL00 (China, LTE) | `0x1fc2` | Own DTB and `init` entry; not yet tested on an AL00 |

The bootloader picks the DTB whose board ID matches, and the kernel builds
one per model from Huawei's own JDN source. `init` reads the variant name
back from `/proc/app_info` and sets the model. The installer checks that
TrustZone is `TZ.BF.3.0.C3-00025`, the version on the L01. The recovery
layout check separately rejects other variants.

Run `python3 recovery/tests/test_layout.py` from this device repository on
a Linux host with g++ to exercise the layout code on a sparse temporary file.
The test generates fresh disk and partition UUIDs and random config data.
It does not access a block device or test the live recovery kernel.

## Extras

- **Battery health** (JdnParts): Settings → Battery → Battery health. A
  Pixel-style page with a Normal / Reduced status, a Battery capacity card
  and battery tips. The tablet's fuel gauge can't measure real capacity, so
  the capacity is an estimate from the battery's age and the charge cycles
  the kernel now counts (against the 4650 mAh design capacity the fuel gauge
  reports), and the page says so. Tell it when the battery was new under
  Battery capacity; cycle counting starts with the first 22.2 boot.
- **Charging optimization** (inside Battery health): the bypass charging from
  earlier versions, with the Android 16 status card. "Limit to N%" charges up to a
  level and holds it there, "Hold current level" stops charging where it is.
  It uses the BQ24296 charger's charge-disable path (`factory_diag` sysfs
  node), and normal charging always comes back when you unplug.
- **Performance** (JdnParts): Settings → System → Performance, split into
  Speed, Game Mode and Memory, with live clocks of both clusters and the GPU
  at the top. It's kiwi's page; the tablet runs the same clock plan.
  - *Speed*: seven profiles. Stock (no boost), Light, Smooth (default),
    Fast and Max wake the fast cores and raise the CPU and GPU floors on
    touch and app launch. Overclock 1 (1651 / 1306 MHz) and Overclock 2
    (1709 / 1363 MHz, GPU 620 MHz) unlock extra clock steps after boot;
    if the tablet restarts by itself within 3 minutes of booting on one,
    the next boot falls back to Max and the page says so. Overclocking is at
    your own risk.
  - *Game Mode*: a gaming boost that holds a clock floor while a game is in
    front (no restart needed), gaming levels, a picker for apps that count as
    games, and a sidebar from the left edge with an FPS and RAM meter, call
    and notification handling, brightness lock, screenshot, screen recording
    and mistouch prevention.
  - *Memory*: a live RAM card with a "Free up RAM" button, how many apps stay
    cached in the background, the zram size (25-100 % of RAM, 75 % by
    default) and an optional swap file in `/data/vendor/swap` (off by
    default).
- **Dolby Atmos**: Settings → Sound & vibration → Dolby Atmos, with the six
  profiles, intelligent and 10/15/20-band equalizers, headphone correction,
  sound effects, a volume boost and a Quick Settings tile. Same DAX3 blobs
  and page as kiwi; it replaces AudioFX.
- **Screen colours**: Settings → Display → Screen colours. Natural (the panel
  as it is), Standard, Cinema and Vivid, through the display engine's picture
  adjustment (`fb0/pa`).
- The eMMC uses the CFQ I/O scheduler.

## Building

`manifests/hwjdn.xml` adds this tree, the kernel (at `kernel/huawei/jdn`) and
the vendor blobs. `hwjdn-kiwi.xml` adds kiwi's device and vendor trees
(hwjdn uses kiwi's `libwcnss_qmi` and legacy camera HALs; kiwi itself is not
built) and `device/qcom/sepolicy-legacy`; `hwjdn-support.xml` adds the
msm8916 CAF HALs and `dtbtool`.

    repo init -u https://github.com/LineageOS/android.git -b lineage-23.2 --git-lfs -g default,-pixel-extra
    mkdir -p .repo/local_manifests
    for m in hwjdn hwjdn-kiwi hwjdn-support; do
      curl -sfL https://raw.githubusercontent.com/Shaheddan/android_device_huawei_hwjdn/lineage-23.2/manifests/$m.xml -o .repo/local_manifests/$m.xml
    done
    repo sync
    bash device/huawei/hwjdn/patches/apply-patches.sh lineage-23.2
    source build/envsetup.sh
    lunch lineage_hwjdn-bp4a-userdebug
    m nothing
    mka bacon

In a tree that also builds kiwi, use `hwjdn.xml` alone next to kiwi's
`kiwi.xml` and `kiwi-support.xml`: they already declare the same projects,
and repo refuses a project declared twice.

Build `userdebug`; the sepolicy tree only relaxes neverallows for
eng/userdebug.

`--git-lfs` matters: the WebView APKs are Git LFS files. If
`external/chromium-webview/prebuilt/arm64/webview.apk` is only a small text
pointer, run `git lfs pull` in `prebuilt/arm64` and `prebuilt/arm`; the build
otherwise fails near the end with "not a valid zip file".

Hosts with 16 GB of RAM need local changes to the build system that are not part
of this repository. They belong to the checkout, not to the device.

## Kernel / vendor

- Kernel: [android_kernel_huawei_hwjdn](https://github.com/Shaheddan/android_kernel_huawei_hwjdn)
  (branch `lineage-23.2`): the `lineage-22.2` kernel with the additions above. Retained hardware features include
  - charge cycle counting in the vm-bms (`qcom,batt-aging-comp` in the L01
    DTS, which the W09 and AL00 include) and `cycle_count` forwarded by the
    bq24296m charger driver
  - the overclock steps (1651.2 / 1708.8 MHz fast cluster, 1305.6 / 1363.2 MHz
    efficient cluster, 620 MHz GPU) on CPR corners 26 / 28 with 1.30 / 1.33 V
    floors, capped at the stock clocks at boot
  - lmkd support: the node-wide reclaim counters in `/proc/vmstat` and the
    "per-node stats" block in `/proc/zoneinfo` that Android's lmkd reads
  - ION: "any heap" requests from userspace stay on the system heap, so
    software codecs no longer land on the modem carveout
  - livedisplay picture adjustment (`fb0/pa`) for Screen colours
- Vendor: [proprietary_vendor_huawei_hwjdn](https://github.com/Shaheddan/proprietary_vendor_huawei_hwjdn)
  (branch `lineage-23.2`) — extracted from Huawei's stock firmware (EMUI 4,
  Android 6.0.1), with the shims patched into the blobs; `rmt_storage` is
  kiwi's dynamically linked build, and the Adreno GL driver is crackling's
  V@145, as on kiwi.
- SELinux: [android_device_qcom_sepolicy-legacy](https://github.com/Shaheddan/android_device_qcom_sepolicy-legacy)
  (branch `lineage-23.2`, shared with kiwi).

## Credits

- LineageOS team (17.1 hwjdn tree, msm8916 platform work)
- acroreiser, whose LeEco Le 2 (s2) 3.10 kernel with eBPF/PSI backports is
  the source of this kernel's Android 13 backports, and whose s2 trees were
  kiwi's main reference for Android 14 and 15
- [TipzTeam](https://codeberg.org/TipzTeam) — `sepolicy-legacy`,
  msm8916-common and wt88047x trees
- The HTC One A9 (hiae) Android 13 tree, used as a boot reference for kiwi's
  port
- niclimcy's wt88047x trees and the cyanogen/Motorola msm8916-common trees,
  used as references in earlier versions of this port
- Huawei, for the JDN kernel source, and the JDN-W09 owner who shared it
  and reported the W09 bugs

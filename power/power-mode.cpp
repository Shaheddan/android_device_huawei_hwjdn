/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/*
 * Power modes the QTI power HAL leaves to the device (TARGET_POWERHAL_MODE_EXT).
 *
 * GAME: Android turns it on while a game is in front and off when it leaves.
 * power-8916.c holds the gaming boost's clock floor for it
 * (Settings > System > Performance > Gaming boost).
 */

#include <aidl/android/hardware/power/BnPower.h>

extern "C" void kiwi_set_game(int on);

namespace aidl {
namespace android {
namespace hardware {
namespace power {
namespace impl {

using ::aidl::android::hardware::power::Mode;

bool isDeviceSpecificModeSupported(Mode type, bool* _aidl_return) {
    if (type != Mode::GAME) return false;
    *_aidl_return = true;
    return true;
}

bool setDeviceSpecificMode(Mode type, bool enabled) {
    if (type != Mode::GAME) return false;
    kiwi_set_game(enabled ? 1 : 0);
    return true;
}

}  // namespace impl
}  // namespace power
}  // namespace hardware
}  // namespace android
}  // namespace aidl

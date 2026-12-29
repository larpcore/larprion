<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.png" />
  <source media="(prefers-color-scheme: light)" srcset="logo.png" />
  <img src="logo.png" width="280" alt="Orion Emu" />
</picture>

### Run Windows PC games and applications on Android

<a href="https://github.com/GunaCharanTeja/Orion/releases"><img src="https://img.shields.io/badge/Download-Beta_1-F59E0B?style=for-the-badge&logo=android&logoColor=white" alt="Download Beta 1" /></a>
<img src="https://img.shields.io/badge/Android-9%2B%20(arm64--v8a)-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 9+ arm64-v8a" />
<a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-2563EB?style=for-the-badge" alt="License: GPL v3" /></a>

<br />

<a href="#features">Features</a> ·
<a href="#direct3d-wrappers">Direct3D Wrappers</a> ·
<a href="#support">Support</a> ·
<a href="#credits--license">Credits</a>

<br /><br />

<img src="docs/images/game-launch.png" width="800" alt="Launching a PC game in Orion Emu" />

</div>

---

## Screenshots

<div align="center">

**Unified Library**

<img src="docs/images/library.png" width="22%" alt="Orion Emu Unified Library" />
<img src="docs/images/library-stores.png" width="22%" alt="Unified Library with Steam, GOG, and Epic Games" />
<img src="docs/images/library-catalog.png" width="22%" alt="Unified Library catalog" />
<img src="docs/images/library-epic.png" width="22%" alt="Unified Library storefronts" />

**Game Page**

<img src="docs/images/game-installed.png" width="32%" alt="Orion Emu Game Page" />
<img src="docs/images/game-store.png" width="32%" alt="Game Page download view" />

</div>

---

## Features

- **Steam, Epic Games & GOG support.** Sign in directly to browse, download, and launch your owned games, with cloud saves, save backups, achievements, trailers, and offline play.
- **Snapdragon & MediaTek.** Built and tuned to run across both Snapdragon and MediaTek devices.
- **Frame generation.** Built-in frame generation for smoother gameplay.
- **And more.** More features await you.

---

## Direct3D Wrappers

- **DXVK + VKD3D** (default): Direct3D 8–12. Recommended across all devices and GPUs. Includes DXVK 2.3.1, D8VK 1.0, and VKD3D-Proton 2.14.1.
- **DXML** (experimental, Mali): Direct3D 8–11. Early-stage Arm Mali translator; incomplete, so expect bugs, glitches, and crashes (cannot compare with DXVK).
- **WineD3D** (fallback): DirectX 1–11. OpenGL/Vulkan translator for very old titles.

---

## Support

<div align="center">

<a href="https://t.me/+RDjo9_ORqXgwODc1"><img src="https://img.shields.io/badge/Telegram-Join_Group-26A5E4?style=for-the-badge&logo=telegram&logoColor=white" alt="Telegram Group" /></a>
<a href="https://ko-fi.com/gunacharanteja"><img src="https://img.shields.io/badge/Ko--fi-Support-FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white" alt="Ko-fi" /></a>
<a href="https://boosty.to/guna_charan_teja"><img src="https://img.shields.io/badge/Boosty-Donate-F15F2C?style=for-the-badge&logo=boosty&logoColor=white" alt="Boosty" /></a>
<img src="https://img.shields.io/badge/UPI_(India)-gunacharanteja%40slc-5F259F?style=for-the-badge" alt="UPI India: gunacharanteja@slc" />
<img src="https://img.shields.io/badge/UPI_(India)-gunacharan%40fam-5F259F?style=for-the-badge" alt="UPI India: gunacharan@fam" />

</div>

---

## AI Usage

Portions of Orion Emu's Android UI, tooling, tests, and documentation were developed with assistance from AI coding tools under human direction, review, and device testing.

---

## Credits & License

Orion Emu is free software under the **GNU General Public License, version 3**. See [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md) for full component notices and attributions.

**Based on** [Winlator](https://github.com/brunodev85/winlator) by BrunoSX and the forks by [coffincolors](https://github.com/coffincolors/winlator) and [Pipetto-crypto](https://github.com/Pipetto-crypto/winlator).

**Components and adaptations from:**

- **Apps and frontends:** [DroidDeck](https://github.com/Droid-Deck/DroidDeck), [GameNative](https://github.com/utkarshdalal/GameNative), Madeira Dock, [BCD](https://github.com/thebcd69/bcd-games), [ZeroFG](https://github.com/hy300leosquizz-ctrl/ZeroFG) (the base of Orion FG)
- **Drivers:** [Banners-Turnip](https://github.com/The412Banner/Banners-Turnip), [Mesa](https://www.mesa3d.org), PanVK builds by zenithblue-oss, faux123 and FristOneRR, Adreno driver builds by The412Banner, StevenMXZ, whitebelyash, WinNative and Weab-chan
- **Emulation:** [FEX-Emu](https://github.com/FEX-Emu/FEX), [Box64](https://github.com/ptitSeb/box64)
- **Graphics translation:** [DXVK](https://github.com/doitsujin/dxvk), [VKD3D-Proton](https://github.com/HansKristian-Work/vkd3d-proton), [D8VK](https://github.com/AlpyneDreams/d8vk), [CNC DDraw](https://github.com/FunkyFr3sh/cnc-ddraw), DXMali
- **Vulkan wrappers:** Pipetto-crypto's Mesa wrapper and [leegao's bionic-vulkan-wrapper](https://github.com/leegao/bionic-vulkan-wrapper); the wrappers of GameNative and FristOneRR are downloaded from their own releases when a game uses one
- **Wine and Proton:** [Wine](https://www.winehq.org), [Proton](https://github.com/ValveSoftware/Proton), with component lists published by The412Banner, nicholasx417 (WinNative) and StevenMXZ
- **Stores:** [JavaSteam](https://github.com/Longi94/JavaSteam) for Steam, BCD's work and its Porthole authors for cloud saves, GameNative and heroic-gogdl notes for GOG and Epic
- **Upscaling and frame generation:** Snapdragon GSR, NVIDIA Image Scaling, AMD FSR, [ZeroFG](https://github.com/hy300leosquizz-ctrl/ZeroFG)
- **Sound, codes and type:** PulseAudio, Oboe, SONiVOX EAS wavetable, ZXing, SpongyCastle, the Inter typeface, nGlide

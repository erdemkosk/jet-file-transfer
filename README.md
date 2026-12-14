# Jet File Transfer

Move files between the devices on your Wi‑Fi. No account, no cloud, no upload
to anyone else's server — the bytes go straight from one device to the other.

<table>
  <tr>
    <td width="50%" valign="top" align="center">
      <img src="docs/media/phone-upload.gif" alt="Sending three files from a phone browser" width="100%"><br>
      <sub><b>On the phone.</b> A browser page, nothing to install.</sub>
    </td>
    <td width="50%" valign="top" align="center">
      <img src="docs/media/phone-panel.gif" alt="The phone panel in the desktop app" width="100%"><br>
      <sub><b>On the computer.</b> Press Start, scan the code.</sub>
    </td>
  </tr>
</table>

---

## What it does

**Computer to computer.** Open the app on two machines on the same network.
They find each other by themselves; pick one from the list and send.

**Phone to computer, and back.** No mobile app. The computer puts up a small
web page on your own network, shows a QR code, and the phone's browser does
the rest. Files the computer offers appear on the same page, ready to save.

Nothing leaves the local network, and the page is only up while you have it
switched on.

<table>
  <tr>
    <td width="45%" valign="top" align="center">
      <img src="docs/media/devices.png" alt="The nearby devices list" width="100%"><br>
      <sub>Devices on the network, found automatically</sub>
    </td>
    <td width="55%" valign="top" align="center">
      <img src="docs/media/phone-page.png" alt="Files the computer is offering to the phone" width="100%"><br>
      <sub>What the computer is offering, on the phone</sub>
    </td>
  </tr>
</table>

---

## Sending from a phone

1. In the app, open the **phone panel** — the QR button in the top bar, or
   **Send from a phone (QR)** on the device screen.
2. Press **Start**. A QR code and an address appear.
3. Scan the code with the phone's camera, or type the address into its
   browser. The phone has to be on the same Wi‑Fi.
4. Pick files on the phone. Each one shows how fast it is going and how long
   is left, and the computer's list fills up as they land.

To send the other way, press **Send files to the phone** and choose them;
they show up on the phone page under *Waiting on the computer*.

The address carries a random token and is served on one network interface
only. While the panel is off, there is no server at all. Only the files you
pick can be downloaded — the save folder is never listed.

---

## Download

Pre-built packages are published on
[GitHub Releases](https://github.com/erdemkosk/jet-file-transfer/releases):

| Platform | File |
|----------|------|
| macOS (Apple Silicon) | `JetFileTransfer-macos-aarch64.dmg` |
| macOS (Intel) | `JetFileTransfer-macos-x64.dmg` |
| Windows | `JetFileTransfer-windows-x64.zip` |
| Linux | `JetFileTransfer-linux-x64.tar.gz` |

Release builds carry their own Java runtime — **you do not need to install
Java** to run the app.

---

## macOS installation

1. Download the DMG for your Mac:
   - Apple Silicon (M1/M2/M3): `JetFileTransfer-macos-aarch64.dmg`
   - Intel Mac: `JetFileTransfer-macos-x64.dmg`
2. Open the DMG and drag **Jet File Transfer** into **Applications**.
3. Run the commands below before the first launch.

### Why a terminal command?

macOS **Gatekeeper** blocks apps that are not signed and notarized by Apple.
These builds are ad-hoc signed, so macOS may say:

> *"Apple cannot verify that JetFileTransfer is free of malware"*

That is not a finding about the app; it means Apple has not reviewed the
build. Clearing the quarantine flag tells macOS you trust this download:

```bash
xattr -cr /Applications/JetFileTransfer.app
open /Applications/JetFileTransfer.app
```

**Without the terminal:** open the app once, then go to **System Settings →
Privacy & Security** and click **Open Anyway**.

> A signed and notarized build needs an Apple Developer account. It may come
> in a future release.

---

## Windows installation

1. Download `JetFileTransfer-windows-x64.zip`.
2. Extract it.
3. Run `JetFileTransfer/JetFileTransfer.exe`.

If SmartScreen warns, click **More info → Run anyway**. The build is
unsigned, which is ordinary for open-source releases.

---

## Linux installation

```bash
tar -xzf JetFileTransfer-linux-x64.tar.gz
./JetFileTransfer/bin/JetFileTransfer
```

---

## Requirements

### Running a release build

| | |
|---|---|
| **Java** | Not needed — bundled in the package |
| **Network** | Wi‑Fi or LAN. The internet is not used for transfers |
| **macOS** | Apple Silicon or Intel; see [macOS installation](#macos-installation) |
| **Windows** | 64-bit Windows 10 or later |
| **Linux** | 64-bit, glibc (most modern distributions) |

### Building from source

| | |
|---|---|
| **Java** | JDK 17 or later |
| **OpenJFX** | 17.0.12, pulled by Maven |
| **Maven** | 3.6+ |
| **Python** | 3 with Pillow, only to regenerate the app icons |

JavaFX has not shipped with the JDK since 11, so [OpenJFX](https://openjfx.io/)
comes in as a Maven dependency; no separate SDK to install.

```bash
git clone https://github.com/erdemkosk/jet-file-transfer.git
cd jet-file-transfer
mvn clean javafx:run
```

Packaging locally:

```bash
mvn clean package -Djavafx.platform=mac-aarch64   # macOS Apple Silicon
mvn clean package -Djavafx.platform=win           # Windows
mvn clean package -Djavafx.platform=linux         # Linux
```

Platform installers are built with `jpackage` in CI — see
[`.github/workflows/release.yml`](.github/workflows/release.yml).

---

## How it is put together

- **Java 17** and **OpenJFX 17**, with **JFoenix** for the controls
- **TCP** for computer-to-computer transfers, over NIO channels with
  `transferTo`, so a file goes from disk to socket without passing through
  the application
- **UDP** broadcast to find devices on the network
- The phone page is served by the JDK's own HTTP server, and uploads are
  streamed to disk — a large video never sits in memory
- **ZXing** draws the QR code, **Gson** holds the settings

---

## Questions

| | |
|---|---|
| Which file types? | All of them |
| Does it use the internet? | No. It needs a local network, but the traffic stays on it |
| Does the phone need an app? | No, only a browser |
| Can two phones send at once? | Yes, and two files arriving under one name are both kept |
| Platforms | macOS, Windows, Linux, and [Android on Google Play](https://play.google.com/store/apps/details?id=com.jetfiletransfer.mek.jetfiletransfer) |

---

## License

Apache 2.0

## Links

- [Releases](https://github.com/erdemkosk/jet-file-transfer/releases)
- [Android on Google Play](https://play.google.com/store/apps/details?id=com.jetfiletransfer.mek.jetfiletransfer)
- [Walkthrough video](https://www.youtube.com/watch?v=g4C_jfIkYe4) (an earlier release)
- [Legacy desktop downloads (SourceForge)](https://sourceforge.net/projects/jet-file-transfer/)

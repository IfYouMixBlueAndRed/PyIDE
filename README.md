# MPyIDE

A Python IDE for Android, built entirely on your phone with Termux.

## Features

- **Editor:** syntax highlighting, file tabs, two rows of coding keys, search across the project and a basic formatter
- **Run and debug:** Python 3.14 on the device, Stop and Rerun, breakpoints, and saved run arguments
- **Terminal:** up to three shell sessions with `python` and `pip`
- **Files:** folders, long-press actions, saving back to phone files, ZIP backup and restore
- **Packages:** install, list and remove with pip
- **Turtle graphics:** drawing, screen taps, timers, on-screen keys and saving images
- **Custom keys:** choose your own two rows of editor keys
- **Themes:** Midnight, Aurora and Light

## Install

Download the APK from the [Releases page](https://github.com/IfYouMixBlueAndRed/PyIDE/releases). Android 8.0 or later is required.

## Build it yourself

In Termux:

```sh
pkg install git
termux-setup-storage
git clone https://github.com/IfYouMixBlueAndRed/PyIDE.git
cd PyIDE
bash build.sh
```

The signed APK is saved to your Downloads folder. Your signing key stays on your device. Never commit it.

## Limitations

- The terminal uses Android's built-in shell. It has no `pkg` command or Git.
- Apart from turtle, graphics libraries such as pygame, Kivy and Panda3D are not supported yet.

## Roadmap

- **Later:** a native graphics window, then pygame

## Credits

- Editor: [CodeMirror](https://codemirror.net/5/). Terminal: [xterm.js](https://xtermjs.org/).
- "Python" and the Python logos are trademarks of the Python Software Foundation. MPyIDE is not affiliated with or endorsed by the PSF.
- The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the [Creative Commons 3.0 Attribution License](https://creativecommons.org/licenses/by/3.0/).

# USB Utility for Android

Write ISO and IMG disk images to a USB drive with your phone, or make a used drive empty again. Made for TalkBack. No root needed.

## Install

Download UsbUtility.apk from the [latest release](../../releases/latest) on your phone and open it. It needs Android 8 or newer, and a phone that can use USB drives.

## Use

1. Plug the USB drive into the phone, with an adapter if needed.
2. Choose image file, and pick the ISO or IMG.
3. Write image to USB drive. Android asks if the app may use the drive: choose OK.
4. Check the drive name and size, then choose Erase and write. Everything on the drive is erased.
5. Wait until you hear Finished. Progress is spoken every 10 percent.

Restore USB drive to empty makes one FAT32 drive.

Android may say the drive was removed or has a problem. That is normal while the app uses it, and after writing an image. Do not let Android format it.

## Limits

- Windows installer ISOs and Apple DMG files need [USB Utility on a computer](https://github.com/jhdrummer3/usb-utility).
- A FAT32 drive can't hold a single file over 4 GB.
- The app can't use a drive that only works in the UAS mode (some fast external disks).

## Tested

On pretend drives, and in a virtual phone with a virtual USB drive: writing, checking and restoring. Not yet tested with a real USB drive, or by ear with TalkBack.

## Build and test

    nix-shell sdk.nix --run ./build.sh
    nix-shell -p jdk17 dosfstools mtools util-linux --run tests/run.sh

## License

GNU GPL version 3 or later.

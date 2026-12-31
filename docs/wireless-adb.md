# Wireless ADB

Sesame Root has a built-in Wireless ADB toggle on the home screen.

## Turn on

1. Run temporary root first, then switch **Wireless ADB** ON on the home screen.
2. On first ON with root active, the app grants itself
   `WRITE_SECURE_SETTINGS` once. After that grant, restoring Wireless
   Debugging no longer needs root.
3. With root, the app also requests the fixed TCP port **5555**. The home
   screen shows `On · <IP>:5555` only when the listening socket on 5555 is
   verified; otherwise it reports the system Wireless Debugging port
   honestly instead of faking 5555.
4. Tap the status line to copy the connect command, then from a computer on
   the same trusted Wi-Fi:

   ```sh
   adb connect <IP>:5555
   adb shell id
   ```

## Auto-restore

While the toggle is ON, Wireless Debugging is restored automatically after
boot and when Wi-Fi reconnects, without re-running temporary root. This is
why the one-time permission grant matters: temporary root does not survive a
reboot, but the grant does.

## Turn off

Switch **Wireless ADB** OFF on the home screen. This stops auto-restore and
turns Wireless Debugging off; USB debugging is left alone. After a reboot
with the toggle OFF, nothing is re-enabled.

## Safety

Only use this on a trusted Wi-Fi network. Anyone on the same network who can
reach the port may try to connect to ADB, so turn it OFF when you do not
need it.

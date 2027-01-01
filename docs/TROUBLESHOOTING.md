# Xscanner troubleshooting — Android Wi-Fi / eSCL scanner not found or scan fails

## Scanner not found
1. Phone and printer on the **same Wi-Fi network** (not mobile data).
2. Avoid **guest networks** and disable **AP/client isolation** on the router — they block phone-to-printer traffic.
3. Turn **VPN off** while scanning.
4. Wake the printer; confirm its own screen shows Wi-Fi connected and an IP address.
5. Check the model supports **eSCL / AirScan / Mopria Scan** (often listed as "AirPrint scanning", "Mopria" or "driverless scan" in the spec sheet).
6. Use **Settings → Add manually** with the printer IP address or hostname.

## Scan fails
- **ADF empty**: load pages in the feeder or switch source to Flatbed.
- **Paper jam / cover open**: clear it on the printer, then retry.
- **Scanner busy**: another job (PC, another phone, copy) is running; wait or cancel it. Xscanner retries briefly on its own.
- **Settings refused (409)**: lower the DPI, change page size/source to one the model supports.
- **Timeout / Wi-Fi loss**: move closer to the router, keep the app in the foreground during long ADF jobs.

## Still stuck?
Open **Settings → Diagnostic log**, copy it, and attach it to a GitHub issue with your printer brand/model and Android version. The log has no document content.

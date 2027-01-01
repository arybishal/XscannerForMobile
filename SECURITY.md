# Security policy

## Reporting
Please report security issues privately via a GitHub issue marked "security" without exploit details, or contact the author via https://bishalaryal.com.np. Do not include scanned document content in reports.

## Design notes
- Scans are processed and stored on-device; no upload, account or analytics.
- Plain HTTP / self-signed certificates are scoped only to the user-selected local scanner.
- Scanner XML is treated as untrusted (DOCTYPE/entities rejected, size limits); scan-job URLs must stay on the selected scanner host.
- Drafts/scans are excluded from Android backup and device transfer; sharing uses FileProvider.
- The in-app updater verifies checksum, package and version before install.

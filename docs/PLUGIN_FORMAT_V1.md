# K.C.H. declarative plugin package v1

K.C.H. currently supports a deliberately limited, declarative plugin format. A plugin adds named HTTPS actions to the in-app plugin list. It does not load APKs, DEX files, native libraries, JavaScript, or other executable code.

## File

Use a UTF-8 JSON file with the `.kchplugin` extension. The importer currently accepts JSON documents up to 64 KiB.

```json
{
  "format": "kch-plugin",
  "formatVersion": 1,
  "id": "example.status",
  "name": "Example status",
  "pluginVersion": "1.0.0",
  "description": "A short description",
  "actions": [
    {
      "label": "Open status page",
      "url": "https://example.org/status"
    }
  ]
}
```

## Validation

- Plugin IDs must be 3-64 characters and contain letters, digits, dots, underscores, or hyphens.
- Name: 1-48 characters.
- Version: at most 24 characters.
- Description: at most 240 characters.
- At most 8 actions.
- Action labels: 1-32 characters.
- Action URLs must be HTTPS URLs with a host.
- Importing a package with an existing ID replaces that plugin.

## Security boundary

V1 stores only validated metadata and HTTPS action URLs. It does not execute plugin-supplied code, grant access to messages, or expose E2EE keys. HTTPS is a transport restriction, not a claim that a plugin publisher or destination is trusted. The user should review the destination before opening it.

Executable extensions, signature verification, permission prompts, and stronger isolation are not implemented in v1 and must not be implied by the current importer.

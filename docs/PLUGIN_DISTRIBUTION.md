# Lyra Code plugin metadata and sources

## Plugin APK

| Field | Where to declare it |
| --- | --- |
| Name | `android:label` on the application in `AndroidManifest.xml`. A localized string resource is supported. |
| Logo (optional) | `android:icon` on the application. Lyra Code loads the icon directly from the APK. |
| Package name, version, version code | Gradle `applicationId`, `versionName`, and `versionCode`. Increase the version code for each update. |
| Size | Byte length of the signed APK. Lyra Code reads it from the file. |
| Minimum Android version | Gradle `minSdk`. |
| Plugin API version | `version` in `assets/lyra-extension.json`. Use `3`. If present, `minHostApi` must also be `3`. |
| Minimum Lyra Code version | `minLyraCodeVersion` in `assets/lyra-extension.json`. Use three numeric components, such as `"4.4.0"`. The host compares the numeric release version, including on debug and beta builds. Declare this for new releases. Existing API 3 APKs can omit it. |
| Priority | `priority` in `assets/lyra-extension.json`. Range `-100` to `100`, default `0`. Higher values resolve first, followed by package name for ties. |
| Description (optional) | Application metadata `plugin.description` with `android:value` in `AndroidManifest.xml`. |

Keep `plugin.entryClass` in the application manifest. Declare extensions in the API 3 manifest's `capabilities` array and use the host API from `:combolite` as a `compileOnly` dependency. The interactive example includes an APK icon and localized description. [Example manifest](../examples/combolite-plugin/src/main/AndroidManifest.xml) · [Example capabilities](../examples/combolite-plugin/src/main/assets/lyra-extension.json)

## Plugin source JSON

Publish a UTF-8 JSON file at an HTTP or HTTPS URL and add the URL under **Settings → Plugins → ⋮ → Set plugin sources**. Lyra Code starts with an empty source list. The file can be an array or an object with a `plugins` array.

```json
{
  "plugins": [
    {
      "name": "Example Plugin",
      "logoUrl": "https://example.org/plugins/example.png",
      "versionName": "1.2.0",
      "versionCode": 12,
      "sizeBytes": 53248,
      "packageName": "org.example.lyraplugin",
      "apiVersion": 3,
      "minLyraCodeVersion": "4.4.0",
      "minAndroidSdk": 26,
      "description": "A short description of the plugin.",
      "developer": "Example Developer",
      "link": "https://github.com/example/lyraplugin/releases",
      "downloadUrl": "https://example.org/plugins/example-1.2.0.apk"
    }
  ]
}
```

`logoUrl`, `description`, and `downloadUrl` are optional. Use absolute HTTP or HTTPS URLs. Set `sizeBytes` to the exact byte length of the signed APK. The catalog shows the developer and opens `link` in the browser. Users can install or update in Lyra Code if `downloadUrl` serves an APK or if the path in `link` ends in `.apk`. Catalogs can include multiple releases of a package.

**Check for updates** refreshes the configured sources and marks installed plugins with a compatible release that has a higher version code. Open the plugin details to install the update, follow its release link, or select a local APK. **Update all plugins** applies the newest compatible APK download for each installed package. Downloaded APKs must match the catalog package name, version code, and size. Updates must use the same APK signing certificate as the installed version. **Restore plugin** reinstalls the local APK saved before the last successful update.

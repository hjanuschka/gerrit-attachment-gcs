# GCS attachment storage for Gerrit

Example `AttachmentStorage` plugin for [Gerrit image attachments](https://issues.gerritcodereview.com/issues/590940687). Gerrit checks the change ACL, validates image uploads, and serves the images; this plugin stores their bytes in a Cloud Storage bucket under `<project>/<change-number>/<git-blob-sha1>`. For Cloud Storage it uses application default credentials and the JSON API. Setting `endpoint` switches to unauthenticated emulator mode for local tests only.

Gerrit keeps the 20-image quota in a shared Git ref and uses compare-and-swap to coordinate uploads across nodes. Gerrit removes image bytes after 30 days when no published comment, change message, or saved draft references them. Use a Gerrit WAR containing the corresponding updated `AttachmentStorage` API, not the earlier PS2 interface. Backend migration remains an administrator operation: do not switch an existing site to this plugin before moving its stored image bytes. This sample has been tested with a local Cloud Storage emulator, not Google Cloud Storage.

## Build and install

Requires Java 21+, Maven, and a locally built Gerrit WAR containing the updated (currently local) `AttachmentStorage` API from [CL 660383](https://gerrit-review.googlesource.com/c/gerrit/+/660383). The script extracts the three Gerrit API JARs from that WAR into ignored `.build-libs/`; it does not commit Gerrit binaries.

```sh
./build.sh /path/to/gerrit-checkout
cp target/attachment-gcs-0.1.0-SNAPSHOT.jar /path/to/site/plugins/attachment-gcs.jar
```

Configure the site in `etc/gerrit.config` and restart Gerrit:

```ini
[attachments]
  enabled = true
[plugin "attachment-gcs"]
  bucket = my-private-attachments
  # Optional for the localgcp emulator only; disables OAuth:
  # endpoint = http://127.0.0.1:19443
```

Without `endpoint`, credentials come from [Google application default credentials](https://cloud.google.com/docs/authentication/application-default-credentials); grant the identity access to the private bucket. Never expose the bucket publicly: Gerrit, not GCS, controls download access.

To exercise byte-accurate write/read and idempotent deletion against an existing localgcp bucket:

```sh
ATTACHMENT_GCS_TEST_ENDPOINT=http://127.0.0.1:19443 \
ATTACHMENT_GCS_TEST_BUCKET=gerrit-attachment-gcs-demo ./build.sh /path/to/gerrit-checkout
```

Only one `AttachmentStorage` plugin should be enabled at a time. Switching from Git or another backend without migrating existing bytes breaks previously posted image URLs. This example was exercised with Gerrit REST upload/download against [localgcp v0.6.0](https://github.com/slokam-ai/localgcp). Its emulator rejected the official Java Cloud Storage SDK's multipart uploads and returned relative resumable-upload URLs, so this sample uses JSON API media uploads. It has not been tested against Google Cloud Storage.

Apache-2.0 licensed. No release binaries are published.

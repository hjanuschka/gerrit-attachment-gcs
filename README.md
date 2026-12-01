# Google Cloud Storage attachment storage for Gerrit

`AttachmentStorage` plugin for [Gerrit image attachments](https://issues.gerritcodereview.com/issues/590940687). Gerrit checks change visibility, validates uploads, and serves images; this plugin stores the bytes in a private Cloud Storage bucket under `<project>/<change-number>/<git-blob-sha1>`. It uses [application default credentials](https://cloud.google.com/docs/authentication/application-default-credentials) and the Cloud Storage JSON API.

Gerrit enforces the 20-image-per-change quota in a shared Git ref and deletes unreferenced uploads after 30 days. Use a Gerrit WAR containing the revised [`AttachmentStorage` API in CL 660383 PS3](https://gerrit-review.googlesource.com/c/gerrit/+/660383/3).

## Build and install

Requires Java 21+, Maven, and a built Gerrit checkout at CL 660383 PS3 or newer. The build script extracts the Gerrit API JARs from that checkout's WAR into ignored `.build-libs/`.

```sh
./build.sh /path/to/gerrit-checkout
cp target/attachment-gcs-0.1.0-SNAPSHOT.jar /path/to/site/plugins/attachment-gcs.jar
```

## Configure Google Cloud Storage

Create a globally unique, private bucket and a service account (replace the example project and bucket):

```sh
PROJECT_ID=my-gcp-project
BUCKET=my-company-gerrit-images
gcloud storage buckets create "gs://$BUCKET" \
  --project="$PROJECT_ID" --location=us-central1 \
  --uniform-bucket-level-access
gcloud iam service-accounts create gerrit-attachments --project="$PROJECT_ID"
gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" \
  --member="serviceAccount:gerrit-attachments@${PROJECT_ID}.iam.gserviceaccount.com" \
  --role=roles/storage.objectUser
```

Run Gerrit with that service account on Google Cloud, or use workload identity federation if Gerrit runs elsewhere. The plugin obtains its credentials via ADC. If you must use a service account key, set `GOOGLE_APPLICATION_CREDENTIALS` in Gerrit's service environment to the restricted key file; do not put credentials in `gerrit.config`.

Set `etc/gerrit.config` and restart Gerrit:

```ini
[attachments]
  enabled = true
[plugin "attachment-gcs"]
  bucket = my-company-gerrit-images
```

Keep the bucket private: Gerrit, not Cloud Storage, controls download access. Enable only one `AttachmentStorage` plugin at a time. If the site already has images in Git or another backend, migrate their bytes before switching or existing image URLs will break. Access requires shared atomic Git ref updates across Gerrit writers. Live Google Cloud Storage deployment has not been verified yet.

Apache-2.0 licensed. No release binaries are published.

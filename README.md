# Google Cloud Storage attachment storage for Gerrit

`AttachmentStorage` plugin for [Gerrit change attachments](https://issues.gerritcodereview.com/issues/590940687). Gerrit checks change visibility and validates uploads; this plugin stores bytes and their content type in a private Cloud Storage bucket under `<project>/<change-number>/<git-blob-sha1>`. The backend accepts non-image files as well. Gerrit accepts only images by default, but sites can allow additional types with `attachments.allowedType`; non-images are downloaded as attachments from Gerrit. It uses [application default credentials](https://cloud.google.com/docs/authentication/application-default-credentials) and the Cloud Storage JSON API.

Gerrit enforces the 20-attachment-per-change quota in a shared Git ref and deletes unreferenced uploads after 30 days. Use a Gerrit WAR containing the [`AttachmentStorage` API in CL 660383 PS8](https://gerrit-review.googlesource.com/c/gerrit/+/660383/8).

## Build and install

Requires Java 21+, Maven, and a built Gerrit checkout at CL 660383 PS8 or newer. The build script extracts the Gerrit API JARs from that checkout's WAR into ignored `.build-libs/`.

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

## Optional direct serving

By default Gerrit checks the change ACL and streams each image from its private Cloud Storage bucket. To keep image bytes off the Gerrit HTTP server, set `publicBaseUrl` to the HTTPS origin (and optional path prefix) that serves the same bucket objects:

```ini
[plugin "attachment-gcs"]
  bucket = my-company-gerrit-images
  publicBaseUrl = https://storage.googleapis.com/my-company-gerrit-images
```

The stable `/changes/.../attachments/...` URL still checks change access before returning a redirect, but **Cloud Storage does not check the change ACL**. Anyone who knows an object URL can fetch any attachment in the public bucket, including non-images and files on private changes. Gerrit never redirects non-image downloads, but the public bucket still exposes their bytes. Only enable this for sites where that exposure is acceptable. The bucket must allow anonymous reads, or use an HTTPS CDN that can serve the objects without Gerrit. For a dedicated public-read bucket, grant the bucket-level object viewer role to `allUsers`:

```sh
gcloud storage buckets add-iam-policy-binding "gs://$BUCKET" \
  --member=allUsers --role=roles/storage.objectViewer
```

To skip the Gerrit redirect for **new comments**, enable direct URLs in uploads and allowlist the storage URL in `etc/gerrit.config`:

```ini
[attachments]
  enabled = true
  insertDirectUrls = true
[change]
  allowMarkdownImagesInComments = true
  additionalAllowedImageUrls = https://storage.googleapis.com/my-company-gerrit-images
```

The editor then stores the public Cloud Storage URL in the comment itself; the browser loads it without requesting Gerrit. Existing comments with `/changes/.../attachments/...` URLs still use Gerrit's redirect. Changing the bucket or CDN hostname requires keeping old public URLs working or updating those comments.

This requires Public Access Prevention to permit public IAM grants. Keep direct serving disabled and the bucket private unless explicitly accepting public image access. Enable only one `AttachmentStorage` plugin at a time. If the site already has images in Git or another backend, migrate their bytes before switching or existing image URLs will break. Access requires shared atomic Git ref updates across Gerrit writers. Live Google Cloud Storage deployment has not been verified yet.

Apache-2.0 licensed. No release binaries are published.

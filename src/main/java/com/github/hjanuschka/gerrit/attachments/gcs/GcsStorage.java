// Copyright (C) 2026 Helmut Januschka
// SPDX-License-Identifier: Apache-2.0

package com.github.hjanuschka.gerrit.attachments.gcs;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.ResourceNotFoundException;
import com.google.gerrit.server.change.AttachmentStorage;
import com.google.gerrit.server.config.PluginConfigFactory;
import com.google.gson.JsonParser;
import com.google.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

public class GcsStorage implements AttachmentStorage {
  private final HttpClient http = HttpClient.newHttpClient();
  private final String base;
  private final String bucket;
  private final GoogleCredentials credentials;
  private final String publicBaseUrl;

  @Inject
  public GcsStorage(PluginConfigFactory configFactory) throws IOException {
    var config = configFactory.getFromGerritConfig("attachment-gcs");
    bucket = config.getString("bucket");
    if (bucket == null || bucket.isBlank()) {
      throw new IllegalArgumentException("plugin.attachment-gcs.bucket is required");
    }
    publicBaseUrl = publicBaseUrl(config.getString("publicBaseUrl"));
    String endpoint = config.getString("endpoint");
    if (endpoint != null) {
      var host = URI.create(endpoint).getHost();
      if (!"localhost".equals(host) && !"127.0.0.1".equals(host) && !"[::1]".equals(host)) {
        throw new IllegalArgumentException("plugin.attachment-gcs.endpoint must be loopback");
      }
    }
    base =
        (endpoint == null ? "https://storage.googleapis.com" : endpoint)
            + "/storage/v1/b/"
            + bucket
            + "/o";
    credentials =
        endpoint == null
            ? GoogleCredentials.getApplicationDefault()
                .createScoped("https://www.googleapis.com/auth/devstorage.read_write")
            : null;
  }

  GcsStorage(String endpoint, String bucket) {
    this(endpoint, bucket, null);
  }

  GcsStorage(String endpoint, String bucket, String publicBaseUrl) {
    this.bucket = bucket;
    this.base = endpoint + "/storage/v1/b/" + bucket + "/o";
    this.credentials = null;
    this.publicBaseUrl = publicBaseUrl(publicBaseUrl);
  }

  private static String publicBaseUrl(String value) {
    if (value == null) return null;
    URI uri = URI.create(value);
    if (!"https".equals(uri.getScheme())
        || uri.getHost() == null
        || uri.getUserInfo() != null
        || uri.getQuery() != null
        || uri.getFragment() != null) {
      throw new IllegalArgumentException(
          "plugin.attachment-gcs.publicBaseUrl must be an HTTPS URL");
    }
    return value.replaceAll("/+$", "");
  }

  private static String key(Project.NameKey project, Change.Id changeId, String id) {
    return project.get() + "/" + changeId.get() + "/" + id;
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static String encodePath(String key) {
    return Arrays.stream(key.split("/", -1))
        .map(part -> encode(part).replace("+", "%20"))
        .collect(Collectors.joining("/"));
  }

  private HttpRequest.Builder request(String url) throws IOException {
    var builder = HttpRequest.newBuilder(URI.create(url));
    if (credentials != null) {
      credentials.refreshIfExpired();
      builder.header("Authorization", "Bearer " + credentials.getAccessToken().getTokenValue());
    }
    return builder;
  }

  private <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
      throws IOException {
    try {
      return http.send(request, handler);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(e);
    }
  }

  @Override
  public void write(
      Project.NameKey project, Change.Id changeId, String id, byte[] bytes, String contentType)
      throws IOException {
    String url =
        base.replace("/storage/v1/", "/upload/storage/v1/")
            + "?uploadType=media&name="
            + encode(key(project, changeId, id));
    var result =
        send(
            request(url)
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    if (result.statusCode() / 100 != 2) {
      throw new IOException("GCS upload failed: " + result.statusCode());
    }
  }

  @Override
  public byte[] read(Project.NameKey project, Change.Id changeId, String id, int maxSize)
      throws IOException, ResourceNotFoundException {
    String url = base + "/" + encode(key(project, changeId, id));
    var metadata = send(request(url).GET().build(), HttpResponse.BodyHandlers.ofString());
    if (metadata.statusCode() == 404) throw new ResourceNotFoundException("Attachment not found");
    if (metadata.statusCode() != 200) {
      throw new IOException("GCS metadata failed: " + metadata.statusCode());
    }
    long size = JsonParser.parseString(metadata.body()).getAsJsonObject().get("size").getAsLong();
    if (size > maxSize) throw new ResourceNotFoundException("Attachment not found");
    var response =
        send(request(url + "?alt=media").GET().build(), HttpResponse.BodyHandlers.ofInputStream());
    try (var body = response.body()) {
      if (response.statusCode() == 404) throw new ResourceNotFoundException("Attachment not found");
      if (response.statusCode() != 200) {
        throw new IOException("GCS attachment read failed: " + response.statusCode());
      }
      byte[] bytes = body.readNBytes(maxSize + 1);
      if (bytes.length > maxSize) throw new ResourceNotFoundException("Attachment not found");
      return bytes;
    }
  }

  @Override
  public Optional<String> directReadUrl(Project.NameKey project, Change.Id changeId, String id) {
    return publicBaseUrl == null
        ? Optional.empty()
        : Optional.of(publicBaseUrl + "/" + encodePath(key(project, changeId, id)));
  }

  @Override
  public void delete(Project.NameKey project, Change.Id changeId, String id) throws IOException {
    var result =
        send(
            request(base + "/" + encode(key(project, changeId, id))).DELETE().build(),
            HttpResponse.BodyHandlers.discarding());
    if (result.statusCode() / 100 != 2 && result.statusCode() != 404) {
      throw new IOException("GCS image deletion failed: " + result.statusCode());
    }
  }
}

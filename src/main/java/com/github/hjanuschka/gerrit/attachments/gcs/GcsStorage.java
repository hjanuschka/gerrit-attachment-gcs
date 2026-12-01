// Copyright (C) 2026 Helmut Januschka
// SPDX-License-Identifier: Apache-2.0

package com.github.hjanuschka.gerrit.attachments.gcs;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.BadRequestException;
import com.google.gerrit.extensions.restapi.ResourceNotFoundException;
import com.google.gerrit.server.change.AttachmentStorage;
import com.google.gerrit.server.config.PluginConfigFactory;
import com.google.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public class GcsStorage implements AttachmentStorage {
  private final HttpClient http = HttpClient.newHttpClient();
  private final String base;
  private final String bucket;
  private final GoogleCredentials credentials;

  @Inject
  public GcsStorage(PluginConfigFactory configFactory) throws IOException {
    var config = configFactory.getFromGerritConfig("attachment-gcs");
    bucket = config.getString("bucket");
    if (bucket == null || bucket.isBlank()) {
      throw new IllegalArgumentException("plugin.attachment-gcs.bucket is required");
    }
    String endpoint = config.getString("endpoint");
    base = (endpoint == null ? "https://storage.googleapis.com" : endpoint)
        + "/storage/v1/b/" + bucket + "/o";
    credentials = endpoint == null
        ? GoogleCredentials.getApplicationDefault()
            .createScoped("https://www.googleapis.com/auth/devstorage.read_write")
        : null;
  }

  private static String key(Project.NameKey project, Change.Id changeId, String id) {
    return project.get() + "/" + changeId.get() + "/" + id;
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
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
  public synchronized String upload(Project.NameKey project, Change.Id changeId, byte[] bytes,
      int maxImages) throws IOException, BadRequestException {
    String id;
    try {
      var digest = MessageDigest.getInstance("SHA-1");
      digest.update(("blob " + bytes.length + "\0").getBytes(StandardCharsets.UTF_8));
      id = HexFormat.of().formatHex(digest.digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
    String prefix = key(project, changeId, "");
    var list = send(request(base + "?prefix=" + encode(prefix)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    if (list.statusCode() != 200) throw new IOException("GCS list failed: " + list.statusCode());
    var listing = JsonParser.parseString(list.body()).getAsJsonObject();
    JsonArray objects = listing.has("items") ? listing.getAsJsonArray("items") : new JsonArray();
    String objectKey = key(project, changeId, id);
    for (var object : objects) {
      if (object.getAsJsonObject().get("name").getAsString().equals(objectKey)) return id;
    }
    if (objects.size() >= maxImages) {
      throw new BadRequestException("Too many attachments on this change");
    }
    String url = base.replace("/storage/v1/", "/upload/storage/v1/")
        + "?uploadType=media&name=" + encode(objectKey);
    var result = send(request(url).header("Content-Type", "application/octet-stream")
        .POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build(),
        HttpResponse.BodyHandlers.discarding());
    if (result.statusCode() / 100 != 2) {
      throw new IOException("GCS upload failed: " + result.statusCode());
    }
    return id;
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
    var response = send(request(url + "?alt=media").GET().build(),
        HttpResponse.BodyHandlers.ofInputStream());
    try (var body = response.body()) {
      if (response.statusCode() == 404) throw new ResourceNotFoundException("Attachment not found");
      if (response.statusCode() != 200) {
        throw new IOException("GCS image read failed: " + response.statusCode());
      }
      byte[] bytes = body.readNBytes(maxSize + 1);
      if (bytes.length > maxSize) throw new ResourceNotFoundException("Attachment not found");
      return bytes;
    }
  }
}

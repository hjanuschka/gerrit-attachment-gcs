// Copyright (C) 2026 Helmut Januschka
// SPDX-License-Identifier: Apache-2.0

package com.github.hjanuschka.gerrit.attachments.gcs;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assume.assumeTrue;

import com.google.gerrit.entities.Change;
import com.google.gson.JsonParser;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.ResourceNotFoundException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.Test;

public class GcsStorageTest {
  @Test
  public void directReadUrlIsOptionalAndEncodesObjectPath() {
    var project = Project.nameKey("team/my repo");
    var change = Change.id(123);
    String id = "a".repeat(40);
    assertEquals(
        java.util.Optional.empty(),
        new GcsStorage("https://storage.googleapis.com", "images")
            .directReadUrl(project, change, id));
    assertEquals(
        "https://storage.googleapis.com/images/team/my%20repo/123/" + id,
        new GcsStorage(
                "https://storage.googleapis.com",
                "images",
                "https://storage.googleapis.com/images/")
            .directReadUrl(project, change, id)
            .orElseThrow());
    assertThrows(
        IllegalArgumentException.class,
        () -> new GcsStorage("https://storage.googleapis.com", "images", "http://bad.example.com"));
  }

  @Test
  public void writeReadDeleteWithConfiguredBucket() throws Exception {
    String endpoint = System.getenv("ATTACHMENT_GCS_TEST_ENDPOINT");
    String bucket = System.getenv("ATTACHMENT_GCS_TEST_BUCKET");
    assumeTrue(endpoint != null && bucket != null);
    var storage = new GcsStorage(endpoint, bucket);
    var project = Project.nameKey("plugin-test");
    var change = Change.id(999002);
    String id = UUID.randomUUID().toString().replace("-", "") + "12345678";
    byte[] data = "%PDF-1.7\n".getBytes(UTF_8);
    storage.write(project, change, id, data, "application/pdf");
    var client = HttpClient.newHttpClient();
    var metadata =
        client.send(
            HttpRequest.newBuilder(
                    URI.create(
                        endpoint + "/storage/v1/b/" + bucket + "/o/plugin-test%2F999002%2F" + id))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertEquals(
        "application/pdf",
        JsonParser.parseString(metadata.body())
            .getAsJsonObject()
            .get("contentType")
            .getAsString());
    assertArrayEquals(data, storage.read(project, change, id, data.length));
    assertThrows(
        ResourceNotFoundException.class, () -> storage.read(project, change, id, data.length - 1));
    storage.delete(project, change, id);
    storage.delete(project, change, id);
    assertThrows(
        ResourceNotFoundException.class, () -> storage.read(project, change, id, data.length));
  }
}

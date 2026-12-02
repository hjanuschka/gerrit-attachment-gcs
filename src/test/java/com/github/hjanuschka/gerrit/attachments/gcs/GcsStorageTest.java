// Copyright (C) 2026 Helmut Januschka
// SPDX-License-Identifier: Apache-2.0

package com.github.hjanuschka.gerrit.attachments.gcs;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assume.assumeTrue;

import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.ResourceNotFoundException;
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
    byte[] data = {1, 2, 3};
    storage.write(project, change, id, data, "image/png");
    assertArrayEquals(data, storage.read(project, change, id, 3));
    assertThrows(ResourceNotFoundException.class, () -> storage.read(project, change, id, 2));
    storage.delete(project, change, id);
    storage.delete(project, change, id);
    assertThrows(ResourceNotFoundException.class, () -> storage.read(project, change, id, 3));
  }
}

package io.github.mjh5153.comply.adapters.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.NoCredentials;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.BucketInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.StorageOptions;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.store.testing.RawArtifactStoreContract;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** The GCS adapter against fake-gcs-server. No cloud project, credentials or network beyond the container. */
@Implements({"ING-13", "ING-17", "DATA-08", "DATA-09", "AC-02", "ING-14"})
class GcsRawArtifactStoreIT {
    static final String BUCKET = "comply-raw-test";
    static GenericContainer<?> fakeGcs;
    static Storage storage;

    @TempDir
    Path dir;

    @BeforeAll
    static void start() {
        fakeGcs = new GenericContainer<>(DockerImageName.parse("fsouza/fake-gcs-server:1.56.1"))
                .withExposedPorts(4443)
                .withCommand("-scheme", "http", "-port", "4443");
        fakeGcs.start();
        String endpoint = "http://" + fakeGcs.getHost() + ":" + fakeGcs.getMappedPort(4443);
        storage = StorageOptions.newBuilder()
                .setHost(endpoint)
                .setProjectId("comply-test")
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
        storage.create(BucketInfo.of(BUCKET));
    }

    @AfterAll
    static void stop() throws Exception {
        storage.close();
        fakeGcs.stop();
    }

    @Test
    @Tag("ING-13")
    void ING13_theEmulatorEnforcesCreateOnlyPreconditions() {
        BlobInfo probe = BlobInfo.newBuilder(BlobId.of(BUCKET, "probe/precondition")).build();
        storage.create(probe, "first".getBytes(StandardCharsets.UTF_8), Storage.BlobTargetOption.doesNotExist());
        StorageException second = null;
        try {
            storage.create(probe, "second".getBytes(StandardCharsets.UTF_8), Storage.BlobTargetOption.doesNotExist());
        } catch (StorageException e) {
            second = e;
        }
        assertThat(second).as("fake-gcs-server must reject an ifGenerationMatch=0 write to an existing object")
                .isNotNull();
        assertThat(second.getCode()).isEqualTo(412);
        assertThat(new String(storage.readAllBytes(probe.getBlobId()), StandardCharsets.UTF_8)).isEqualTo("first");
    }

    @Test
    @Tag("ING-13")
    @Tag("ING-17")
    @Tag("DATA-08")
    @Tag("DATA-09")
    @Tag("AC-02")
    void ING13_ING17_DATA08_DATA09_AC02_theGcsStorePassesTheStoreContract() throws Exception {
        RawArtifactStoreContract.verify(new GcsRawArtifactStore(storage, BUCKET), dir);
    }

    @Test
    @Tag("ING-14")
    void ING14_openStreamsAStoredObjectAndAMissingObjectIsEmpty() throws Exception {
        GcsRawArtifactStore store = new GcsRawArtifactStore(storage, BUCKET);
        byte[] content = "x".repeat(3 * 1024 * 1024).getBytes(StandardCharsets.UTF_8);
        storage.create(BlobInfo.newBuilder(BlobId.of(BUCKET, "probe/open")).build(), content);

        Optional<InputStream> opened = store.open("probe/open");

        assertThat(opened).isPresent();
        try (InputStream in = opened.get()) {
            assertThat(in).isNotInstanceOf(java.io.ByteArrayInputStream.class);
            assertThat(in.readAllBytes()).isEqualTo(content);
        }
        assertThat(store.open("probe/absent")).isEmpty();
    }
}

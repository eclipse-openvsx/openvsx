/******************************************************************************
 * Copyright (c) 2020 TypeFox and others
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *****************************************************************************/
package org.eclipse.openvsx;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.SimpleKey;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;

import org.eclipse.openvsx.adapter.ExtensionQueryResult;
import org.eclipse.openvsx.cache.LatestExtensionVersionVSCodeCacheKeyGenerator;
import org.eclipse.openvsx.json.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.openvsx.cache.CacheService.CACHE_LATEST_EXTENSION_VERSION_VSCODE;
import static org.eclipse.openvsx.cache.CacheService.CACHE_NAMESPACE_DETAILS_JSON;

/**
 * {@code @Isolated}: publishes a fixed "EditorConfig"/"editorconfig" namespace and extension rather than a
 * unique-per-run name, colliding with {@code VSCodeGalleryExtensionQueryCompressionIntegrationTest}, which
 * queries for the same fixture.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles({ "test", "test_search" })
@Isolated
class IntegrationTest extends AbstractPostgresContainerTest {

    protected final Logger logger = LoggerFactory.getLogger(IntegrationTest.class);

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate restTemplate;

    @Autowired
    RestTemplate nonRedirectingRestTemplate;

    @Autowired
    TestService testService;

    @Autowired
    CacheManager cacheManager;

    private String apiCall(String path) {
        return "http://localhost:" + port + path;
    }

    @Test
    void testPublishExtension() throws Exception {
        testService.createUser();
        createNamespace();
        getNamespaceMetadata("/api/editorconfig");
        getNamespaceMetadata("/api/editorconfig/details");
        getNamespaceMetadata("/api/EditorConfig/details");
        namespaceDetailsCachedOnce();
        duplicateNamespaceLowercase();
        verifyToken();
        publishExtension();

        // Wait a bit until the publish extension background job has finished
        Thread.sleep(15000);

        getExtensionMetadata("/api/editorconfig/editorconfig");
        getExtensionMetadata("/api/editorconfig/editorconfig/0.16.6");
        getExtensionMetadata("/api/editorconfig/editorconfig/latest");
        getExtensionMetadata("/api/editorconfig/editorconfig/universal");
        getExtensionMetadata("/api/editorconfig/editorconfig/universal/0.16.6");
        getExtensionMetadata("/api/editorconfig/editorconfig/universal/latest");
        getLatestVSCodeMetadata("/vscode/gallery/editorconfig/editorconfig/latest");
        getLatestVSCodeMetadata("/vscode/gallery/EditorConfig/EditorConfig/latest");
        latestVSCodeMetadataCachedOnce();

        getVersionsMetadata("editorconfig", "editorconfig", null);
        getVersionsMetadata("editorconfig", "editorconfig", "universal");

        getVersionReferencesMetadata("/api/editorconfig/editorconfig/version-references");
        getVersionReferencesMetadata("/api/editorconfig/editorconfig/universal/version-references");

        getReviews();

        getFile("/api/editorconfig/editorconfig/latest/file/download");
        getFile("/api/editorconfig/editorconfig/universal/latest/file/download");
        getFile("/api/editorconfig/editorconfig/0.16.6/file/download");
        getFile("/api/editorconfig/editorconfig/universal/0.16.6/file/download");
        getFile("/api/editorconfig/editorconfig/latest/file/editorconfig.editorconfig-0.16.6.vsix");
        getFile("/api/editorconfig/editorconfig/universal/latest/file/editorconfig.editorconfig-0.16.6.vsix");
        getFile("/api/editorconfig/editorconfig/0.16.6/file/editorconfig.editorconfig-0.16.6.vsix");
        getFile("/api/editorconfig/editorconfig/universal/0.16.6/file/editorconfig.editorconfig-0.16.6.vsix");
        getFile("/vscode/asset/editorconfig/editorconfig/0.16.6/Microsoft.VisualStudio.Services.VSIXPackage");
        getFile(
                "/vscode/asset/editorconfig/editorconfig/0.16.6/Microsoft.VisualStudio.Services.VSIXPackage?targetPlatform=universal");
        getFile("/vscode/unpkg/editorconfig/editorconfig/0.16.6");
        getFile("/vscode/unpkg/editorconfig/editorconfig/0.16.6/extension.vsixmanifest");

        getVscodeDownloadLink();

        // Wait a bit until the new entry has landed in the search index
        Thread.sleep(2000);
        searchExtension();
        publishDuplicateExtensionLowercase();
    }

    private void createNamespace() {
        var requestBody = new NamespaceJson();
        requestBody.setName("EditorConfig");
        var response = restTemplate.postForEntity(
                apiCall("/api/-/namespace/create?token={token}"),
                requestBody,
                ResultJson.class,
                "test_token");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getError()).isNull();
        assertThat(response.getBody().getSuccess()).isEqualTo("Created namespace " + requestBody.getName());
    }

    private void duplicateNamespaceLowercase() {
        var requestBody = new NamespaceJson();
        requestBody.setName("editorconfig");
        var response = restTemplate.postForEntity(
                apiCall("/api/-/namespace/create?token={token}"),
                requestBody,
                ResultJson.class,
                "test_token");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getSuccess()).isNull();
        assertThat(response.getBody().getError()).isEqualTo("Namespace already exists: EditorConfig");
    }

    private void getNamespaceMetadata(String path) {
        var response = restTemplate.getForEntity(apiCall(path), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var json = response.getBody();
        assertThat(json).isNotNull();
        assertThat(json.get("error")).isNull();
        assertThat(json.get("name").asString()).isEqualTo("EditorConfig");
    }

    // Every spelling of a namespace must share one entry, or evicting by the stored name misses the others.
    private void namespaceDetailsCachedOnce() {
        var cache = cacheManager.getCache(CACHE_NAMESPACE_DETAILS_JSON);
        assertThat(cache).isNotNull();
        assertThat(cache.get("editorconfig")).isNotNull();
        assertThat(cache.get("EditorConfig")).isNull();
    }

    private void verifyToken() {
        // Sent via Authorization: Bearer rather than the query parameter, exercising the header
        // path end to end (real request parsing, real filter chain) rather than only the query one.
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, "Bearer test_token");
        var response = restTemplate.exchange(
                apiCall("/api/editorconfig/verify-pat"),
                HttpMethod.GET,
                new HttpEntity<Void>(headers),
                ResultJson.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var json = response.getBody();
        assertThat(json).isNotNull();
        assertThat(json.getError()).isNull();
        assertThat(json.getSuccess()).isEqualTo("Valid token");
    }

    private void publishExtension() throws IOException {
        try (var stream = getClass().getResourceAsStream("EditorConfig.EditorConfig-0.16.6.vsix")) {
            var bytes = stream.readAllBytes();
            var response = restTemplate.postForEntity(
                    apiCall("/api/-/publish?token={token}"),
                    bytes,
                    ExtensionJson.class,
                    "test_token");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(response.getBody().getError()).isNull();
            assertThat(response.getBody().getName()).isEqualTo("EditorConfig");
        }
    }

    private void publishDuplicateExtensionLowercase() throws IOException {
        try (var stream = getClass().getResourceAsStream("editorconfig.editorconfig-0.16.6-2.vsix")) {
            var bytes = stream.readAllBytes();
            var response = restTemplate.postForEntity(
                    apiCall("/api/-/publish?token={token}"),
                    bytes,
                    ExtensionJson.class,
                    "test_token");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().getError())
                    .isEqualTo("Extension editorconfig.editorconfig 0.16.6 is already published.");
        }
    }

    private void getExtensionMetadata(String url) {
        var response = restTemplate.getForEntity(apiCall(url), ExtensionJson.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getDescription()).isEqualTo("EditorConfig Support for Visual Studio Code");
    }

    private void getLatestVSCodeMetadata(String url) {
        var response = restTemplate.getForEntity(apiCall(url), ExtensionQueryResult.Extension.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().versions().getFirst().version()).isEqualTo("0.16.6");
    }

    // Every spelling of an extension's id must share one entry, or evicting by the stored names misses the others.
    private void latestVSCodeMetadataCachedOnce() {
        var cache = cacheManager.getCache(CACHE_LATEST_EXTENSION_VERSION_VSCODE);
        assertThat(cache).isNotNull();
        assertThat(
                cache.get(new LatestExtensionVersionVSCodeCacheKeyGenerator().generate("EditorConfig", "EditorConfig")))
                .isNotNull();
        assertThat(cache.get(new SimpleKey("EditorConfig", "EditorConfig"))).isNull();
    }

    private void getVersionsMetadata(String namespace, String extension, String target) {
        var path = "/api/" + namespace + "/" + extension;
        if (target != null) {
            path += "/" + target;
        }

        var response = restTemplate.getForEntity(apiCall(path + "/versions"), VersionsJson.class);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getVersions().size()).isEqualTo(1);

        var version = "0.16.6";
        var versionPath = path + "/" + version;
        assertThat(response.getBody().getVersions().get(version)).isEqualTo(apiCall(versionPath));
    }

    private void getVersionReferencesMetadata(String path) {
        var response = restTemplate.getForEntity(apiCall(path), VersionReferencesJson.class);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getVersions().size()).isEqualTo(1);
        assertThat(response.getBody().getVersions().getFirst().getVersion()).isEqualTo("0.16.6");
    }

    private void getFile(String path) {
        logger.info(path);
        var response = restTemplate.getForEntity(apiCall(path), byte[].class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotEmpty();
    }

    private void getReviews() {
        var response = restTemplate
                .getForEntity(apiCall("/api/editorconfig/editorconfig/reviews"), ReviewListJson.class);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getError()).isNull();
        assertThat(response.getBody().getReviews().size()).isZero();
    }

    private void searchExtension() {
        var response = restTemplate.getForEntity(apiCall("/api/-/search?query=editorconfig"), SearchResultJson.class);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getExtensions().size()).isEqualTo(1);
        assertThat(response.getBody().getExtensions().getFirst().getDescription())
                .isEqualTo("EditorConfig Support for Visual Studio Code");
    }

    void getVscodeDownloadLink() throws URISyntaxException {
        var path = "/vscode/gallery/publishers/editorconfig/vsextensions/editorconfig/0.16.6/vspackage";
        var response = nonRedirectingRestTemplate.getForEntity(apiCall(path), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        var expectedPath = "/vscode/asset/EditorConfig/EditorConfig/0.16.6/Microsoft.VisualStudio.Services.VSIXPackage";
        assertThat(response.getHeaders().getLocation()).isEqualTo(new URI(apiCall(expectedPath)));
    }
}

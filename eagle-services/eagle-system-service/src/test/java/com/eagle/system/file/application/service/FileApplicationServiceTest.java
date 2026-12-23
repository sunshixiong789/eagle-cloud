package com.eagle.system.file.application.service;

import com.eagle.system.file.domain.port.FileWriteGuard;
import com.eagle.system.file.domain.port.FileScopePort;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.util.SecurityUtils;
import com.eagle.system.file.application.support.FileUploadTransactions;
import com.eagle.system.file.domain.model.FileMetadata;
import com.eagle.system.file.domain.model.enums.FileErrorCode;
import com.eagle.system.file.domain.port.FileStoragePort;
import com.eagle.system.file.domain.repository.FileMetadataRepository;
import com.eagle.system.file.config.FileStorageProperties;
import com.eagle.system.file.interfaces.controller.FileController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FileApplicationServiceTest {

    private static final Long USER_ID = 1024L;
    private static final String OTHER_USER_ID = "9999";
    private static final String BUCKET = "test-bucket";
    private static final String FAKE_URL = "http://storage/test-bucket/key";

    private FileMetadataRepository fileRepository;
    private FileStoragePort storageService;
    private FileStorageProperties properties;
    private FileUploadTransactions uploads;
    private FileApplicationService service;

    private FileScopePort.Scope scope = Mockito.mock(FileScopePort.Scope.class);
    private final FileScopePort scopes = () -> scope;
    private MockedStatic<SecurityUtils> securityMock;

    @BeforeEach
    void setUp() {
        Mockito.lenient().when(scope.permits(any())).thenReturn(true);
        fileRepository = Mockito.mock(FileMetadataRepository.class);
        storageService = Mockito.mock(FileStoragePort.class);
        properties = new FileStorageProperties();
        properties.setBucket(BUCKET);
        properties.setMaxSizeMb(1);
        uploads = Mockito.mock(FileUploadTransactions.class);
        service = new FileApplicationService(fileRepository, storageService, properties, uploads, scopes, Mockito.mock(FileWriteGuard.class));

        securityMock = Mockito.mockStatic(SecurityUtils.class);
        securityMock.when(SecurityUtils::getCurrentUserId).thenReturn(USER_ID);
        securityMock.when(() -> SecurityUtils.hasRole(anyString())).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        securityMock.close();
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    void downloadsExistingFileFromItsPersistedBucketAndObjectKey() {
        String bucket = "previous-bucket";
        String objectKey = "1024/2026/05/16/abc.pdf";
        var metadata = new FileUploadTransactions.Location(bucket, objectKey, "report.pdf", "application/pdf", 100L);
        InputStream storedFile = Mockito.mock(InputStream.class);
        when(uploads.locate(1L)).thenReturn(metadata);
        when(storageService.download(bucket, objectKey)).thenReturn(storedFile);

        assertSame(storedFile, service.download(1L).input());
    }

    @Nested
    @DisplayName("upload")
    class Upload {
        private final ArgumentCaptor<FileMetadata> reservation = ArgumentCaptor.forClass(FileMetadata.class);

        private void stubReservation() {
            when(uploads.reserve(reservation.capture(), any())).thenAnswer(invocation -> {
                FileMetadata metadata = invocation.getArgument(0);
                ReflectionTestUtils.setField(metadata, "id", 1L);
                return metadata;
            });
        }


        @Test
        @DisplayName("应Upload有效文件")
        void shouldUploadValidFile() {
            MultipartFile file = new MockMultipartFile("file", "report.pdf",
                    "application/pdf", "hello".getBytes());
            when(storageService.upload(eq(BUCKET), anyString(), any(), anyLong(), anyString()))
                    .thenReturn(FAKE_URL);
            stubReservation();
            when(uploads.publish(1L)).thenAnswer(invocation -> {
                var saved = reservation.getValue();
                saved.publishUpload();
                return Optional.of(saved);
            });

            FileMetadata response = service.upload(file).metadata();

            assertNotNull(response);
            assertEquals("report.pdf", response.getOriginalName());
            assertEquals(5L, response.getSize());
            assertEquals("application/pdf", response.getContentType());
            assertEquals(USER_ID.toString(), response.getUploadedBy());

            FileMetadata saved = reservation.getValue();
            assertEquals(BUCKET, saved.getBucket());
            assertEquals("report.pdf", saved.getOriginalName());
            assertEquals(USER_ID.toString(), saved.getUploadedBy());
        }

        @Test
        @DisplayName("多租户开启时对象 Key 自动带 tenantId 前缀，缺失租户上下文则拒绝上传")
        void shouldPrefixObjectKeyWithTenantIdAndFailClosedWhenUnbound() {
            TenantProperties props = new TenantProperties();
            props.setEnabled(true);
            TenantRuntime.configureForTest(props);

            MultipartFile file = new MockMultipartFile("file", "report.pdf",
                    "application/pdf", "hello".getBytes());

            // 未绑定租户时拒绝上传，且不触发底层 OSS 写入
            assertThrows(ForbiddenException.class, () -> service.upload(file));
            verify(storageService, never()).upload(anyString(), anyString(), any(), anyLong(), anyString());

            when(storageService.upload(eq(BUCKET), anyString(), any(), anyLong(), anyString()))
                    .thenReturn(FAKE_URL);
            stubReservation();
            when(uploads.publish(1L)).thenAnswer(invocation -> {
                var saved = reservation.getValue();
                saved.publishUpload();
                return Optional.of(saved);
            });

            FileMetadata saved = TenantContextHolder.runAsTenant("t_acme", () -> service.upload(file).metadata());
            assertNotNull(saved);
            org.assertj.core.api.Assertions.assertThat(saved.getObjectKey())
                    .startsWith("t_acme/" + USER_ID + "/");
        }

        @Test
        @DisplayName("对象存储失败时返回待处理文件 ID，后台使用原内容和原键发布")
        void shouldReplayReservedUploadWhenStorageFails() throws Exception {
            stubReservation();
            var file = new MockMultipartFile("file", "x.pdf", "application/pdf", new byte[]{1, 2});
            when(storageService.upload(anyString(), anyString(), any(), anyLong(), anyString()))
                    .thenThrow(FileErrorCode.FILE_UPLOAD_FAILED.toServiceException())
                    .thenReturn(FAKE_URL);
            var receipt = service.upload(file);
            org.assertj.core.api.Assertions.assertThat(receipt.pending()).isTrue();
            FileMetadata metadata = receipt.metadata();
            verify(uploads, never()).publish(any());
            when(uploads.claim(metadata.getId())).thenReturn(Optional.of(
                    new FileUploadTransactions.Upload(metadata, file.getBytes())));
            service.retryUpload(metadata.getId());
            verify(uploads).publish(metadata.getId());
            verify(storageService, Mockito.times(2)).upload(eq(BUCKET), eq(metadata.getObjectKey()), any(),
                    eq(2L), eq("application/pdf"));
        }

        @Test
        @DisplayName("上传后发布事务失败时返回 202 和查询地址，完成后同一地址返回 200")
        void shouldReturnPollLocationWhenPublicationFails() {
            stubReservation();
            when(uploads.publish(1L)).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db"));
            var controller = new FileController(service);
            var response = controller.upload(new MockMultipartFile("file", "x.pdf", "application/pdf", new byte[]{1}), null);
            assertEquals(202, response.getStatusCode().value());
            var location = response.getHeaders().getLocation();
            assertEquals("/api/files/1/info", java.net.URI.create("/api/files").resolve(location).getPath());
            assertEquals("/system/api/files/1/info", java.net.URI.create("/system/api/files").resolve(location).getPath());
            assertEquals(1L, response.getBody().id());
            FileMetadata metadata = reservation.getValue();
            when(fileRepository.findUploadStatus(1L, USER_ID.toString())).thenReturn(Optional.of(metadata));
            assertEquals(202, controller.info(1L).getStatusCode().value());
            metadata.publishUpload();
            assertEquals(200, controller.info(1L).getStatusCode().value());
        }

        @Test
        @DisplayName("读取上传内容失败时不会保留空任务或写入存储")
        void shouldSkipReservationWhenMultipartReadFails() throws Exception {
            MultipartFile file = Mockito.mock(MultipartFile.class);
            when(file.getOriginalFilename()).thenReturn("x.pdf");
            when(file.getSize()).thenReturn(1L);
            when(file.getBytes()).thenThrow(new java.io.IOException("read failed"));
            assertThrows(com.eagle.common.exception.ServiceException.class, () -> service.upload(file));
            Mockito.verifyNoInteractions(uploads, storageService);
        }

        @Test
        @DisplayName("文件名超 255 字符应拒绝，超长 Content-Type 应降级为 application/octet-stream")
        void shouldRejectOverlongFilenameAndFallbackOverlongContentType() {
            String tooLongName = "a".repeat(252) + ".pdf";
            MultipartFile badFile = new MockMultipartFile("file", tooLongName, "application/pdf", new byte[]{1});
            assertThrows(com.eagle.common.exception.DomainException.class, () -> service.upload(badFile));
            Mockito.verifyNoInteractions(uploads, storageService);

            String tooLongType = "application/" + "x".repeat(120);
            MultipartFile okFile = new MockMultipartFile("file", "report.pdf", tooLongType, "hello".getBytes());
            when(storageService.upload(eq(BUCKET), anyString(), any(), anyLong(), eq("application/octet-stream")))
                    .thenReturn(FAKE_URL);
            stubReservation();
            when(uploads.publish(1L)).thenAnswer(invocation -> {
                var saved = reservation.getValue();
                saved.publishUpload();
                return Optional.of(saved);
            });

            FileMetadata metadata = service.upload(okFile).metadata();
            assertEquals("application/octet-stream", metadata.getContentType());
        }

        @Test
        @DisplayName("暂存事务失败时不会写入对象存储")
        void shouldSkipStorageWhenReservationFails() {
            when(uploads.reserve(any(), any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db"));
            var file = new MockMultipartFile("file", "x.pdf", "application/pdf", new byte[]{1});
            assertThrows(org.springframework.dao.DataAccessResourceFailureException.class, () -> service.upload(file));
            Mockito.verifyNoInteractions(storageService);
        }

        @Test
        @DisplayName("应拒绝空")
        void shouldRejectEmpty() {
            MultipartFile empty = new MockMultipartFile("file", "x.pdf", "application/pdf", new byte[0]);
            DomainException ex = assertThrows(DomainException.class, () -> service.upload(empty));
            assertEquals(FileErrorCode.FILE_EMPTY.getCode(), ex.getErrorCode().getCode());
            verify(storageService, never()).upload(anyString(), anyString(), any(), anyLong(), anyString());
        }

        @Test
        @DisplayName("应拒绝Oversize")
        void shouldRejectOversize() {
            byte[] tooLarge = new byte[(int) properties.getMaxSizeBytes() + 1];
            MultipartFile big = new MockMultipartFile("file", "x.pdf", "application/pdf", tooLarge);
            DomainException ex = assertThrows(DomainException.class, () -> service.upload(big));
            assertEquals(FileErrorCode.FILE_TOO_LARGE.getCode(), ex.getErrorCode().getCode());
        }

        @Test
        @DisplayName("应拒绝Unsupported")
        void shouldRejectUnsupported() {
            MultipartFile exe = new MockMultipartFile("file", "evil.exe",
                    "application/x-msdownload", "x".getBytes());
            DomainException ex = assertThrows(DomainException.class, () -> service.upload(exe));
            assertEquals(FileErrorCode.UNSUPPORTED_FILE_TYPE.getCode(), ex.getErrorCode().getCode());
        }

        @Test
        @DisplayName("应拒绝路径Traversal")
        void shouldRejectPathTraversal() {
            MultipartFile evil = new MockMultipartFile("file", "../etc/passwd.txt",
                    "text/plain", "x".getBytes());
            DomainException ex = assertThrows(DomainException.class, () -> service.upload(evil));
            assertEquals(FileErrorCode.INVALID_FILE_NAME.getCode(), ex.getErrorCode().getCode());
        }
    }

    @Nested
    @DisplayName("getMetadata")
    class GetMetadata {

        @Test
        @DisplayName("应返回Metadata")
        void shouldReturnMetadata() {
            FileMetadata metadata = FileMetadata.create(BUCKET, "1024/2026/05/16/abc.pdf",
                    "report.pdf", 100L, "application/pdf", null, USER_ID.toString());
            when(fileRepository.findUploadStatus(1L, USER_ID.toString())).thenReturn(Optional.of(metadata));

            FileMetadata response = service.getUploadStatus(1L).metadata();

            assertEquals("report.pdf", response.getOriginalName());
            assertEquals(100L, response.getSize());
        }

        @Test
        @DisplayName("应抛出不Found")
        void shouldThrowNotFound() {
            when(fileRepository.findUploadStatus(404L, USER_ID.toString())).thenReturn(Optional.empty());
            NotFoundException ex = assertThrows(NotFoundException.class, () -> service.getUploadStatus(404L));
            assertEquals(FileErrorCode.FILE_NOT_FOUND.getCode(), ex.getErrorCode().getCode());
        }
    }

    @Nested
    @DisplayName("delete")
    class Delete {

        @Test
        @DisplayName("所有者Can删除")
        void ownerCanDelete() {
            FileMetadata metadata = FileMetadata.create(BUCKET, "key",
                    "x.pdf", 10L, "application/pdf", null, USER_ID.toString());
            when(fileRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(metadata));
            when(fileRepository.save(any(FileMetadata.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            service.delete(1L);

            verify(fileRepository).save(metadata);
        }

        @Test
        @DisplayName("管理员Can删除")
        void adminCanDelete() {
            securityMock.when(() -> SecurityUtils.hasRole("admin")).thenReturn(true);
            FileMetadata metadata = FileMetadata.create(BUCKET, "key",
                    "x.pdf", 10L, "application/pdf", null, OTHER_USER_ID);
            when(fileRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(metadata));
            when(fileRepository.save(any(FileMetadata.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            service.delete(1L);

            verify(fileRepository).save(metadata);
        }

        @Test
        @DisplayName("other用户Cannot删除")
        void otherUserCannotDelete() {
            FileMetadata metadata = FileMetadata.create(BUCKET, "key",
                    "x.pdf", 10L, "application/pdf", null, OTHER_USER_ID);
            when(fileRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(metadata));

            DomainException ex = assertThrows(DomainException.class, () -> service.delete(1L));
            assertEquals(FileErrorCode.FILE_ACCESS_DENIED.getCode(), ex.getErrorCode().getCode());
            verify(fileRepository, never()).save(any());
        }
    }
    @Test
    @DisplayName("跨租户即使拥有全部数据范围也禁止下载、查看和删除")
    void shouldDenyForeignFileWhenAllGranted() {
        var file = Mockito.mock(FileMetadata.class);
        when(file.getTenantId()).thenReturn("other");
        when(fileRepository.findByIdAndDeletedFalse(8L)).thenReturn(java.util.Optional.of(file));
        when(fileRepository.findUploadStatus(8L, USER_ID.toString())).thenReturn(java.util.Optional.of(file));
        scope = new FileScopePort.Scope("target", true, java.util.Set.of());
        when(uploads.locate(8L)).thenThrow(com.eagle.system.file.domain.model.enums.FileErrorCode.FILE_NOT_FOUND.toNotFoundException());
        assertThrows(NotFoundException.class, () -> service.download(8L));
        assertThrows(NotFoundException.class, () -> service.getUploadStatus(8L));
        assertThrows(NotFoundException.class, () -> service.delete(8L));
        verify(fileRepository, never()).save(any());
    }

    @Test
    @DisplayName("上传键格式不合规或文件名包含路径时不预留空间")
    void shouldRejectInvalidMetadataWhenReservingUpload() {
        var file = new MockMultipartFile("file", "x.txt", null, new byte[]{1});
        for (var key : java.util.List.of("", " ", "x\n", "k".repeat(129))) {
            var ex = assertThrows(DomainException.class, () -> service.upload(file, key));
            assertEquals(FileErrorCode.INVALID_KEY, ex.getErrorCode());
        }
        for (var name : java.util.List.of("dir/x.txt", "dir\\x.txt", "x\0.txt", "", " ")) {
            var ex = assertThrows(DomainException.class, () ->
                    service.upload(new MockMultipartFile("file", name, null, new byte[]{1})));
            assertEquals(FileErrorCode.INVALID_FILE_NAME, ex.getErrorCode());
        }
        for (var name : java.util.List.of("file", "file.")) {
            var ex = assertThrows(DomainException.class, () ->
                    service.upload(new MockMultipartFile("file", name, null, new byte[]{1})));
            assertEquals(FileErrorCode.UNSUPPORTED_FILE_TYPE, ex.getErrorCode());
        }
        securityMock.when(SecurityUtils::getCurrentUserId).thenReturn(null);
        assertThrows(DomainException.class, () -> service.upload(file));
        Mockito.verifyNoInteractions(uploads, storageService);
    }

    @Test
    @DisplayName("传输丢失后命中同一预留，未发布与发布后重试均不二次写入")
    void shouldReturnOriginalFileWhenIdempotentRequestIsRetried() {
        var file = new MockMultipartFile("file", "x.txt", " ", new byte[]{1, 2});
        var prior = FileMetadata.pendingUpload(BUCKET, "stable", "x.txt", 2L, "application/octet-stream", "1024");
        ReflectionTestUtils.setField(prior, "id", 82L);
        prior.bindUpload("hash", "digest");
        assertThrows(IllegalStateException.class, () -> prior.bindUpload("second", "different"));
        when(uploads.reserveOnce(any(), any(), anyString(), anyString()))
                .thenReturn(new FileUploadTransactions.Reservation(prior, false));
        var controller = new FileController(service);
        assertEquals(202, controller.upload(file, "retry").getStatusCode().value());
        verify(uploads).checkRecovery(82L);
        prior.publishUpload();
        assertThrows(IllegalStateException.class, () -> prior.bindUpload("second", "different"));
        assertEquals(201, controller.upload(file, "retry").getStatusCode().value());
        assertEquals(82L, controller.upload(file, "retry").getBody().id());
        Mockito.verifyNoInteractions(storageService);
        verify(uploads, never()).publish(any());
    }

    @Test
    @DisplayName("同租户四个上传占满后拒绝第五个，其他租户可写，失败后释放名额")
    void shouldReleaseTenantPermitsWhenConcurrentReservationsFail() throws Exception {
        var tenants = new TenantProperties();
        tenants.setEnabled(true);
        TenantRuntime.configureForTest(tenants);
        var entered = new java.util.concurrent.CountDownLatch(4);
        var release = new java.util.concurrent.CountDownLatch(1);
        var file = new MockMultipartFile("file", "x.txt", "text/plain", new byte[]{1});
        when(uploads.reserve(any(), any())).thenAnswer(invocation -> {
            if ("red".equals(TenantContextHolder.getTenantId())) {
                entered.countDown();
                org.junit.jupiter.api.Assertions.assertTrue(release.await(8, java.util.concurrent.TimeUnit.SECONDS));
            }
            throw new org.springframework.dao.DataAccessResourceFailureException("fixture");
        });
        Runnable reserve = () -> assertThrows(org.springframework.dao.DataAccessResourceFailureException.class,
                () -> service.upload(file));
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            try {
                for (int i = 0; i < 4; i++) {
                    tasks.add(pool.submit(() -> {
                        try (var auth = Mockito.mockStatic(SecurityUtils.class)) {
                            auth.when(SecurityUtils::getCurrentUserId).thenReturn(USER_ID);
                            TenantContextHolder.runAsTenant("red", reserve);
                        }
                    }));
                }
                org.junit.jupiter.api.Assertions.assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
                TenantContextHolder.runAsTenant("red", () -> {
                    var busy = assertThrows(com.eagle.common.exception.ConflictException.class, () -> service.upload(file));
                    assertEquals(FileErrorCode.BUSY, busy.getErrorCode());
                });
                TenantContextHolder.runAsTenant("blue", reserve);
            } finally {
                release.countDown();
            }
            for (var task : tasks) {
                task.get(5, java.util.concurrent.TimeUnit.SECONDS);
            }
            TenantContextHolder.runAsTenant("red", reserve);
            Mockito.verifyNoInteractions(storageService);
        }
    }

    @Test
    @DisplayName("按授权范围导出文件，空范围不读取当前租户全量数据")
    void shouldConstrainInventoryWhenOwnerScopeChanges() {
        var page = org.springframework.data.domain.PageRequest.of(0, 10);
        scope = new FileScopePort.Scope("red", false, java.util.Set.of());
        org.junit.jupiter.api.Assertions.assertTrue(service.inventory(page).isEmpty());
        Mockito.verifyNoInteractions(fileRepository);
        scope = new FileScopePort.Scope("red", false, java.util.Set.of("42"));
        service.inventory(page);
        verify(fileRepository).findByTenantIdAndDeletedFalseAndUploadedByIn("red", java.util.Set.of("42"), page);
        scope = new FileScopePort.Scope("red", true, java.util.Set.of());
        service.inventory(page);
        verify(fileRepository).findByTenantIdAndDeletedFalse("red", page);
    }
}

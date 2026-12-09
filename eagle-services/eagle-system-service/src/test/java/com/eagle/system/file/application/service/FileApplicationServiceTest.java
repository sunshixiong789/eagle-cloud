package com.eagle.system.file.application.service;

import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.util.SecurityUtils;
import com.eagle.system.file.domain.model.FileMetadata;
import com.eagle.system.file.domain.model.enums.FileErrorCode;
import com.eagle.system.file.domain.port.FileStoragePort;
import com.eagle.system.file.domain.repository.FileMetadataRepository;
import com.eagle.system.file.config.FileStorageProperties;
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
    private FileApplicationService service;

    private MockedStatic<SecurityUtils> securityMock;

    @BeforeEach
    void setUp() {
        fileRepository = Mockito.mock(FileMetadataRepository.class);
        storageService = Mockito.mock(FileStoragePort.class);
        properties = new FileStorageProperties();
        properties.setBucket(BUCKET);
        properties.setMaxSizeMb(1);
        service = new FileApplicationService(fileRepository, storageService, properties);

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
        FileMetadata metadata = FileMetadata.create(bucket, objectKey,
                "report.pdf", 100L, "application/pdf", null, USER_ID.toString());
        InputStream storedFile = Mockito.mock(InputStream.class);
        when(fileRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(metadata));
        when(storageService.download(bucket, objectKey)).thenReturn(storedFile);

        assertSame(storedFile, service.download(1L).input());
    }

    @Nested
    @DisplayName("upload")
    class Upload {

        @Test
        @DisplayName("应Upload有效文件")
        void shouldUploadValidFile() {
            MultipartFile file = new MockMultipartFile("file", "report.pdf",
                    "application/pdf", "hello".getBytes());
            when(storageService.upload(eq(BUCKET), anyString(), any(), anyLong(), anyString()))
                    .thenReturn(FAKE_URL);
            when(fileRepository.save(any(FileMetadata.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            FileMetadata response = service.upload(file);

            assertNotNull(response);
            assertEquals("report.pdf", response.getOriginalName());
            assertEquals(5L, response.getSize());
            assertEquals("application/pdf", response.getContentType());
            assertEquals(USER_ID.toString(), response.getUploadedBy());

            ArgumentCaptor<FileMetadata> captor = ArgumentCaptor.forClass(FileMetadata.class);
            verify(fileRepository).save(captor.capture());
            FileMetadata saved = captor.getValue();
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
            when(fileRepository.save(any(FileMetadata.class)))
                    .thenAnswer(invocation -> invocation.getArgument(0));

            FileMetadata saved = TenantContextHolder.runAsTenant("t_acme", () -> service.upload(file));
            assertNotNull(saved);
            org.assertj.core.api.Assertions.assertThat(saved.getObjectKey())
                    .startsWith("t_acme/" + USER_ID + "/");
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
            when(fileRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(metadata));

            FileMetadata response = service.getMetadata(1L);

            assertEquals("report.pdf", response.getOriginalName());
            assertEquals(100L, response.getSize());
        }

        @Test
        @DisplayName("应抛出不Found")
        void shouldThrowNotFound() {
            when(fileRepository.findByIdAndDeletedFalse(404L)).thenReturn(Optional.empty());
            NotFoundException ex = assertThrows(NotFoundException.class, () -> service.getMetadata(404L));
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
}

package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.KernelLayout;
import com.neptune.auth.mapper.KernelLayoutMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class KernelLayoutServiceUploadTest {
    private static Map<String, Object> body(String guid) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("guid", guid);
        body.put("image_age", 1);
        body.put("pdb_name", "ntkrnlmp.pdb");
        body.put("eprocess_size", 2624);
        body.put("pid", 1088);
        body.put("vm", 1664);
        body.put("section_base", 1312);
        body.put("create_time", 1128);
        body.put("working_set", 136);
        body.put("full_size", 320);
        body.put("instance", 0);
        body.put("instance_size", 192);
        body.put("working_set_width", 8);
        body.put("support_kind", "full");
        return body;
    }

    @Test void insertsNewClientLayoutEnabled() {
        KernelLayoutMapper mapper = mock(KernelLayoutMapper.class);
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.insert(any(KernelLayout.class))).thenReturn(1);
        KernelLayoutService service = new KernelLayoutService(mapper);

        Map<String, Object> out = service.uploadFromClient(
                body("248AB5CD0A913049450C64B1067C7A93"), "hwid-new", "127.0.0.1");

        assertEquals(Boolean.TRUE, out.get("inserted"));
        assertEquals(Boolean.FALSE, out.get("existed"));
        ArgumentCaptor<KernelLayout> captor = ArgumentCaptor.forClass(KernelLayout.class);
        verify(mapper).insert((KernelLayout) captor.capture());
        KernelLayout row = captor.getValue();
        assertEquals("248AB5CD0A913049450C64B1067C7A93", row.getGuid());
        assertEquals(1, row.getImageAge());
        assertEquals(1, row.getEnabled());
        assertEquals(136, row.getWorkingSet());
        assertEquals("full", row.getSupportKind());
    }

    @Test void existingClientLayoutIsNotOverwritten() {
        KernelLayoutMapper mapper = mock(KernelLayoutMapper.class);
        KernelLayout existing = new KernelLayout();
        existing.setGuid("248AB5CD0A913049450C64B1067C7A93");
        existing.setImageAge(1);
        existing.setEnabled(0);
        when(mapper.selectOne(any())).thenReturn(existing);
        KernelLayoutService service = new KernelLayoutService(mapper);

        Map<String, Object> out = service.uploadFromClient(
                body("248AB5CD0A913049450C64B1067C7A93"), "hwid-existing", "127.0.0.1");

        assertEquals(Boolean.FALSE, out.get("inserted"));
        assertEquals(Boolean.TRUE, out.get("existed"));
        verify(mapper, never()).insert(any(KernelLayout.class));
        verify(mapper, never()).updateById(any(KernelLayout.class));
    }

    @Test void rejectsOutOfBoundsLayout() {
        KernelLayoutMapper mapper = mock(KernelLayoutMapper.class);
        when(mapper.selectOne(any())).thenReturn(null);
        KernelLayoutService service = new KernelLayoutService(mapper);
        Map<String, Object> body = body("248AB5CD0A913049450C64B1067C7A93");
        body.put("vm", 2500);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.uploadFromClient(body, "hwid-bad", "127.0.0.1"));
        assertTrue(ex.getMessage().contains("偏移越界"));
        verify(mapper, never()).insert(any(KernelLayout.class));
    }

    @Test void limitsRepeatedClientUploads() {
        KernelLayoutMapper mapper = mock(KernelLayoutMapper.class);
        KernelLayout existing = new KernelLayout();
        existing.setGuid("248AB5CD0A913049450C64B1067C7A93");
        existing.setImageAge(1);
        when(mapper.selectOne(any())).thenReturn(existing);
        KernelLayoutService service = new KernelLayoutService(mapper);
        Map<String, Object> body = body("248AB5CD0A913049450C64B1067C7A93");

        for (int i = 0; i < 5; i++) {
            service.uploadFromClient(body, "hwid-limit", "127.0.0.1");
        }
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.uploadFromClient(body, "hwid-limit", "127.0.0.1"));
        assertTrue(ex.getMessage().contains("过于频繁"));
    }
}

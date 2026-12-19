package com.example.elderly.service.impl;

import com.example.elderly.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DataBackupServiceImplTest {
    @Test
    void isolatedRestoreRejectsNonFixtureDatabaseNamesBeforeLoadingBackup() {
        DataBackupServiceImpl service = new DataBackupServiceImpl();

        assertThatThrownBy(() -> service.restoreBackupToDatabase(1L, "elderly_care"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("恢复目标必须是隔离演练数据库");
    }
}

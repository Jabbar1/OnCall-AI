package com.qcs.oncall.app.persistence;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EnvironmentValidationTest {
    @Test void invalidKeysActorsAndRevisionsNeverReachDatabase() {
        var jdbc = mock(JdbcTemplate.class);
        var transactions = mock(TransactionTemplate.class);
        var repository = new JdbcEnvironmentRepository(jdbc, transactions, Clock.systemUTC());
        assertThrows(IllegalArgumentException.class, () -> repository.create("bad key",true,"actor"));
        assertThrows(IllegalArgumentException.class, () -> repository.create("test",true,null));
        assertThrows(IllegalArgumentException.class, () -> repository.setEnabled("test",false,-1,"actor"));
        verifyNoInteractions(jdbc,transactions);
    }
}

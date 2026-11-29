package com.qcs.oncall.core.registry;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConnectorRegistryTest {
    private ConnectorType type() {
        var type=mock(ConnectorType.class);
        when(type.descriptor()).thenReturn(new ConnectorType.Descriptor("synthetic",1,Set.of("mock.query")));
        return type;
    }
    @Test void duplicateDescriptorsAreRejected() {
        assertThrows(IllegalArgumentException.class,()->new ConnectorRegistry(List.of(type(),type()),mock(ConnectorRepository.class),mock(ApplicationRepository.class)));
    }
    @Test void unknownTypeAndBadRevisionNeverReachPersistence() {
        var repository=mock(ConnectorRepository.class);
        var registry=new ConnectorRegistry(List.of(type()),repository,mock(ApplicationRepository.class));
        assertThrows(IllegalArgumentException.class,()->registry.createInstance("unknown","instance","mock://x",true,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.setInstanceEnabled("instance",false,-1,"actor"));
        verifyNoInteractions(repository);
    }
    @Test void unsupportedOperationsCannotCreateBindings() {
        var repository=mock(ConnectorRepository.class);
        when(repository.instance("instance")).thenReturn(Optional.of(new ConnectorRepository.Instance(1,"instance","synthetic","mock://x",true,0)));
        var registry=new ConnectorRegistry(List.of(type()),repository,mock(ApplicationRepository.class));
        assertThrows(IllegalArgumentException.class,()->registry.bind("service","local","instance","binding",true,Map.of(),Set.of("shell.run"),"actor"));
        verify(repository,never()).createBinding(anyLong(),anyLong(),anyString(),anyBoolean(),anyMap(),anySet(),anyString());
    }
    @Test void descriptorAndBindingCollectionsAreImmutable() {
        var ops=new HashSet<>(Set.of("mock.query"));
        var mapping=new HashMap<>(Map.of("resource","synthetic"));
        var descriptor=new ConnectorType.Descriptor("synthetic",1,ops);
        var binding=new ConnectorRepository.Binding(1,1,"binding",1,true,mapping,ops,0);
        ops.clear(); mapping.clear();
        assertEquals(Set.of("mock.query"),descriptor.operations());
        assertEquals(Set.of("mock.query"),binding.operations());
        assertEquals("synthetic",binding.mapping().get("resource"));
    }
}

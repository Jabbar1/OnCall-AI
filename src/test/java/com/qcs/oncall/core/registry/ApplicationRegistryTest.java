package com.qcs.oncall.core.registry;

import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ApplicationRegistryTest {
    @Test void rejectsInvalidInputBeforePersistence() {
        var repository=mock(ApplicationRepository.class);
        var registry=new ApplicationRegistry(repository);
        assertThrows(IllegalArgumentException.class,()->registry.register("bad service","local",null,"team",true,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.register("service",null,null,"team",true,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.register("service","local","bad profile","team",true,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.register("service","local",null," ",true,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.register("service","local",null,"team",true,null));
        assertThrows(IllegalArgumentException.class,()->registry.update("service","local",null,"team",true,-1,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.createProfile("a".repeat(65),"actor"));
        verifyNoInteractions(repository);
    }
    @Test void lookupAlwaysIncludesEnvironment() {
        var repository=mock(ApplicationRepository.class);
        new ApplicationRegistry(repository).find("service","local");
        verify(repository).find("service","local");
        verifyNoMoreInteractions(repository);
    }
    @Test void rejectsUnsafeProfileDefaultsAndUnboundedLists() {
        var repository=mock(ApplicationRepository.class);
        var registry=new ApplicationRegistry(repository);
        assertThrows(IllegalArgumentException.class,()->registry.createProfile("profile",java.util.Map.of("bad key",true),"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.updateProfile("profile",null,0,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.updateProfile("profile",java.util.Map.of(),-1,"actor"));
        assertThrows(IllegalArgumentException.class,()->registry.profiles(-1,50));
        assertThrows(IllegalArgumentException.class,()->registry.applications("local",0,201));
        assertThrows(IllegalArgumentException.class,()->registry.applications(null,0,50));
        verifyNoInteractions(repository);
    }

    @Test void profileDefaultsAreImmutableSnapshots() {
        var input=new java.util.HashMap<String,Boolean>(); input.put("mock.poll",true);
        var profile=new ApplicationRepository.Profile(1,"profile",input,0);
        input.put("mock.poll",false);
        assertTrue(profile.defaults().get("mock.poll"));
        assertThrows(UnsupportedOperationException.class,()->profile.defaults().put("mock.query",true));
    }

}

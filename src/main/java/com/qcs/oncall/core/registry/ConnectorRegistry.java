package com.qcs.oncall.core.registry;

import com.qcs.oncall.api.contract.connector.ConnectorType;
import com.qcs.oncall.api.contract.repository.ApplicationRepository;
import com.qcs.oncall.api.contract.repository.ConnectorRepository;
import java.util.*;

public final class ConnectorRegistry {
    private final Map<String,ConnectorType> types;
    private final ConnectorRepository repository;
    private final ApplicationRepository applications;
    public ConnectorRegistry(List<ConnectorType> implementations, ConnectorRepository repository, ApplicationRepository applications) {
        Map<String,ConnectorType> catalog=new HashMap<>();
        for (var type : implementations)
            if (catalog.putIfAbsent(type.descriptor().key(),type)!=null)
                throw new IllegalArgumentException("Duplicate connector type");
        this.types=Map.copyOf(catalog); this.repository=repository; this.applications=applications;
    }
    public List<ConnectorType.Descriptor> descriptors() {
        return types.values().stream().map(ConnectorType::descriptor).sorted(Comparator.comparing(ConnectorType.Descriptor::key)).toList();
    }
    public void verifyPersistedTypes() {
        for (var stored : repository.descriptors()) {
            if (!stored.equals(type(stored.key()).descriptor()))
                throw new IllegalStateException("Persisted connector schema does not match registered code");
        }
    }
    private ConnectorType type(String key) {
        var type=types.get(key);
        if(type==null) throw new IllegalArgumentException("Unsupported connector type");
        return type;
    }
    private static void key(String key) {
        if(key==null || !key.matches("[a-z][a-z0-9_-]{0,127}")) throw new IllegalArgumentException("Invalid connector key");
    }
    private static void actor(String actor) {
        if(actor==null || !actor.matches("[A-Za-z0-9@._:-]{1,128}")) throw new IllegalArgumentException("Invalid actor");
    }
    private static void revision(long revision) {
        if(revision<0) throw new IllegalArgumentException("Invalid revision");
    }
    private long application(String service, String environment) {
        key(service); key(environment);
        return applications.find(service,environment).orElseThrow(ConnectorRepository.Missing::new).id();
    }
    public ConnectorRepository.Instance createInstance(String typeKey,String key,String endpoint,boolean enabled,String actor) {
        key(key); actor(actor); var type=type(typeKey); type.validateEndpoint(endpoint);
        return repository.createInstance(type.descriptor(),key,endpoint,enabled,actor);
    }
    public Optional<ConnectorRepository.Instance> instance(String key) { key(key); return repository.instance(key); }
    public ConnectorRepository.Instance setInstanceEnabled(String key,boolean enabled,long revision,String actor) {
        key(key); actor(actor); revision(revision);
        return repository.setInstanceEnabled(key,enabled,revision,actor);
    }
    public ConnectorRepository.Binding bind(String service,String environment,String instanceKey,String bindingKey,
            boolean enabled,Map<String,String> mapping,Set<String> operations,String actor) {
        key(instanceKey); key(bindingKey); actor(actor);
        var instance=repository.instance(instanceKey).orElseThrow(ConnectorRepository.Missing::new);
        var safeMapping=Map.copyOf(mapping); var safeOperations=Set.copyOf(operations);
        validate(instance.typeKey(),safeMapping,safeOperations);
        return repository.createBinding(application(service,environment),instance.id(),bindingKey,enabled,safeMapping,safeOperations,actor);
    }
    public Optional<ConnectorRepository.Binding> binding(String service,String environment,String key) {
        key(key); return repository.binding(application(service,environment),key);
    }
    public ConnectorRepository.Binding updateBinding(String service,String environment,String bindingKey,
            boolean enabled,Map<String,String> mapping,Set<String> operations,long revision,String actor) {
        key(bindingKey); actor(actor); revision(revision);
        long appId=application(service,environment);
        var binding=repository.binding(appId,bindingKey).orElseThrow(ConnectorRepository.Missing::new);
        // Instance ID is immutable on a binding; resolve its declared type through the repository below.
        var safeMapping=Map.copyOf(mapping); var safeOperations=Set.copyOf(operations);
        var instance=repository.instanceById(binding.instanceId()).orElseThrow(ConnectorRepository.Missing::new);
        validate(instance.typeKey(),safeMapping,safeOperations);
        return repository.updateBinding(appId,bindingKey,enabled,safeMapping,safeOperations,revision,actor);
    }
    private void validate(String typeKey,Map<String,String> mapping,Set<String> operations) {
        var type=type(typeKey);
        if (!type.descriptor().operations().containsAll(operations)) throw new IllegalArgumentException("Unsupported operation");
        type.validateMapping(mapping);
    }
}

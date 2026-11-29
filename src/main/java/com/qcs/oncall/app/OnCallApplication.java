package com.qcs.oncall.app;

import com.qcs.oncall.app.security.MockRuntimeGuard;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class OnCallApplication {
    public static void main(String[] args) {
        createApplication().run(args);
    }

    static SpringApplication createApplication() {
        SpringApplication application = new SpringApplication(OnCallApplication.class);
        application.addInitializers(context -> MockRuntimeGuard.verify(context.getEnvironment()));
        return application;
    }
}

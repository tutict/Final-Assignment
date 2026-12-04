package finalassignmentbackend.config.websocket;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/**
 * Scans @WsAction methods and stores them as (serviceName + "#" + actionName) -> handler.
 */
@Slf4j
@ApplicationScoped
public class WsActionRegistry {

    private static final String BASE_PACKAGE = "finalassignmentbackend.service";

    private final Map<String, HandlerMethod> registry = new HashMap<>();

    @Inject
    BeanManager beanManager;

    @PostConstruct
    void init() {
        log.info("---- WsActionRegistry init start ----");
        int candidates = 0;

        // getBeans returns candidates before Object-level alternative resolution;
        // resolve each service type independently rather than selecting alternatives
        // for the unrelated universal Object lookup.
        for (Bean<?> candidate : beanManager.getBeans(Object.class, Any.Literal.INSTANCE)) {
            Class<?> actualClass = candidate.getBeanClass();
            candidates++;
            if (!actualClass.getPackageName().startsWith(BASE_PACKAGE)) {
                continue;
            }
            Bean<?> effective = beanManager.resolve(beanManager.getBeans(actualClass, candidate.getQualifiers().toArray(java.lang.annotation.Annotation[]::new)));
            Object bean = beanManager.getReference(effective, actualClass, beanManager.createCreationalContext(effective));

            for (Method method : actualClass.getMethods()) {
                WsAction action = method.getAnnotation(WsAction.class);
                if (action == null) {
                    continue;
                }
                String key = action.service() + "#" + action.action();
                registry.put(key, new HandlerMethod(bean, method, action));
                log.info("Registered WsAction: key={}, method={}.{}", key, actualClass.getSimpleName(), method.getName());
            }
        }

        if (registry.isEmpty()) {
            throw new IllegalStateException("WsActionRegistry is EMPTY; CDI candidates=" + candidates + ", package=" + BASE_PACKAGE);
        }
        log.info("---- WsActionRegistry init end, total size={} ----", registry.size());
    }

    public HandlerMethod getHandler(String serviceName, String actionName) {
        return registry.get(serviceName + "#" + actionName);
    }

    @Getter
    public static class HandlerMethod {
        private final Object bean;
        private final Method method;
        private final WsAction wsAction;

        public HandlerMethod(Object bean, Method method, WsAction wsAction) {
            this.bean = bean;
            this.method = method;
            this.wsAction = wsAction;
        }
    }
}

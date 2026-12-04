package finalassignmentbackend.config;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.apache.ibatis.session.SqlSessionFactory;

/** Quarkiverse 2.4.2 does not discover CDI InnerInterceptor producers. */
@ApplicationScoped
public class MybatisPlusConfig {
    void install(@Observes @Priority(1) StartupEvent event, SqlSessionFactory sessions) {
        boolean optimistic = false;
        for (org.apache.ibatis.plugin.Interceptor installed : sessions.getConfiguration().getInterceptors()) {
            if (installed instanceof MybatisPlusInterceptor plugin) {
                for (var inner : plugin.getInterceptors()) {
                    if (inner instanceof OptimisticLockerInnerInterceptor) optimistic = true;
                    if (inner instanceof PaginationInnerInterceptor pagination) {
                        pagination.setOverflow(true);
                        pagination.setMaxLimit(500L);
                    }
                }
            }
        }
        if (!optimistic) {
            MybatisPlusInterceptor plugin = new MybatisPlusInterceptor();
            plugin.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
            sessions.getConfiguration().addInterceptor(plugin);
        }
    }
}

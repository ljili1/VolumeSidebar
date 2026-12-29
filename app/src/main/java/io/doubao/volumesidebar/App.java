package io.doubao.volumesidebar;

import android.app.Application;

import java.util.concurrent.CopyOnWriteArraySet;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * 模块 App 进程：绑定框架服务（XposedService），
 * 用于激活状态显示与远程配置读写。
 */
public class App extends Application implements XposedServiceHelper.OnServiceListener {

    public interface ServiceStateListener {
        void onServiceStateChanged(XposedService service);
    }

    private static volatile XposedService service;
    private static final CopyOnWriteArraySet<ServiceStateListener> LISTENERS =
            new CopyOnWriteArraySet<>();

    public static void addServiceStateListener(ServiceStateListener l, boolean notifyImmediately) {
        LISTENERS.add(l);
        if (notifyImmediately) l.onServiceStateChanged(service);
    }

    public static void removeServiceStateListener(ServiceStateListener l) {
        LISTENERS.remove(l);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        XposedServiceHelper.registerListener(this);
    }

    @Override
    public void onServiceBind(XposedService s) {
        service = s;
        for (ServiceStateListener l : LISTENERS) l.onServiceStateChanged(s);
    }

    @Override
    public void onServiceDied(XposedService s) {
        service = null;
        for (ServiceStateListener l : LISTENERS) l.onServiceStateChanged(null);
    }
}

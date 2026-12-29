package io.github.yuxioyr.scanferry;

import android.net.nsd.*;
import android.os.*;
import java.net.Inet4Address;
import java.util.ArrayDeque;

@SuppressWarnings("deprecation")
final class Discovery implements NsdManager.DiscoveryListener {
    interface Found { void device(String name,String address); }
    private final NsdManager manager;
    private final Found found;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ArrayDeque<NsdServiceInfo> pending=new ArrayDeque<>();
    private boolean resolving, stopped;

    Discovery(NsdManager manager,Found found) {
        this.manager=manager; this.found=found;
    }
    void start() {
        try { manager.discoverServices("_uscan._tcp.",NsdManager.PROTOCOL_DNS_SD,this); }
        catch(RuntimeException e) { stopped=true; }
    }
    void stop() {
        if(stopped) return;
        stopped=true;
        try { manager.stopServiceDiscovery(this); } catch(RuntimeException ignored) {}
    }
    @Override public void onServiceFound(NsdServiceInfo service) {
        main.post(()->{ if(!stopped && pending.size()<32) { pending.add(service); resolveNext(); }});
    }
    @Override public void onServiceLost(NsdServiceInfo service) {}
    @Override public void onDiscoveryStarted(String type) {}
    @Override public void onDiscoveryStopped(String type) {}
    @Override public void onStartDiscoveryFailed(String type,int error) { main.post(this::stop); }
    @Override public void onStopDiscoveryFailed(String type,int error) {}

    private void resolveNext() {
        if(stopped || resolving || pending.isEmpty()) return;
        resolving=true;
        try {
            manager.resolveService(pending.remove(),new NsdManager.ResolveListener() {
                @Override public void onServiceResolved(NsdServiceInfo info) {
                    main.post(()->{
                        if(!stopped && info.getHost() instanceof Inet4Address) {
                            String address=info.getHost().getHostAddress();
                            if(info.getPort()!=80) address+=":"+info.getPort();
                            found.device(info.getServiceName(),address);
                        }
                        resolving=false; resolveNext();
                    });
                }
                @Override public void onResolveFailed(NsdServiceInfo info,int err) {
                    main.post(()->{ resolving=false; resolveNext(); });
                }
            });
        } catch(RuntimeException e) { resolving=false; resolveNext(); }
    }
}

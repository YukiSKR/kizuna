package com.yume.kizuna;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

final class NetUtils {

    private NetUtils() {
    }

    /**
     * 获取本机所有可用于局域网访问的 IPv4 地址，Wi-Fi / 热点网卡排在前面。
     */
    static List<String> getLocalIps() {
        List<String> preferred = new ArrayList<String>();
        List<String> others = new ArrayList<String>();
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                String n = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.ROOT);
                // 跳过移动数据、VPN、隧道等电脑无法访问的网卡
                if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp")
                        || n.startsWith("clat") || n.startsWith("tun") || n.startsWith("ppp")
                        || n.startsWith("dummy") || n.startsWith("sit") || n.startsWith("ip6tnl")) {
                    continue;
                }
                boolean wifi = n.startsWith("wlan") || n.startsWith("wifi") || n.startsWith("ap")
                        || n.startsWith("swlan") || n.startsWith("p2p");
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress() && a.isSiteLocalAddress()) {
                        String ip = a.getHostAddress();
                        if (wifi) {
                            if (!preferred.contains(ip)) {
                                preferred.add(ip);
                            }
                        } else if (!others.contains(ip)) {
                            others.add(ip);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        LinkedHashSet<String> all = new LinkedHashSet<String>();
        all.addAll(preferred);
        all.addAll(others);
        return new ArrayList<String>(all);
    }

    /**
     * 获取本机在局域网中的首选 IPv4 地址，优先 Wi-Fi / 热点网卡。
     */
    static String getLocalIp() {
        List<String> ips = getLocalIps();
        return ips.isEmpty() ? "127.0.0.1" : ips.get(0);
    }
}

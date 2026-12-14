package hev.htproxy

/** Wrapper JNI de hev-socks5-tunnel (libhev-socks5-tunnel.so compilée par le workflow). Le nom de classe doit rester identique. */
object TProxyService {
    init { System.loadLibrary("hev-socks5-tunnel") }
    @JvmStatic external fun TProxyStartService(configPath: String, fd: Int)
    @JvmStatic external fun TProxyStopService()
    @JvmStatic external fun TProxyGetStats(): LongArray?
}

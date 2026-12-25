package io.github.seancheung.airplayer.service;

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface

/** Select one unambiguous connected private LAN. Never chooses VPN/cellular or a wildcard. */
internal class ReceiverLan private constructor(
    val network: Network, val interfaceName: String, val scope: Int, val wifi: Boolean,
    val ipv4: ByteArray, val prefix4: Int, val ipv6: ByteArray?, val prefix6: Int
) {
    fun same(other: ReceiverLan?): Boolean {
        if(other==null || network!=other.network || interfaceName!=other.interfaceName ||
            scope!=other.scope || wifi!=other.wifi || prefix4!=other.prefix4 || prefix6!=other.prefix6 ||
            !ipv4.contentEquals(other.ipv4))return false
        return if(ipv6==null)other.ipv6==null else other.ipv6!=null && ipv6.contentEquals(other.ipv6)
    }
    fun matches(props: LinkProperties): Boolean = same(from(network, props, wifi))
    fun matches(caps: NetworkCapabilities): Boolean = allowed(caps) &&
        wifi==caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)

    companion object {
        private fun allowed(caps: NetworkCapabilities?): Boolean {
            if(caps==null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))return false
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) xor
                   caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }
        fun select(manager: ConnectivityManager): ReceiverLan? { return try {
            val active=manager.activeNetwork ?: return null
            val all=manager.allNetworks
            // Pre-33 Android NSD cannot scope advertisements to a particular Network.
            // Conservatively reject multiple available networks on every supported API.
            if(all.size!=1 || all[0]!=active)return null
            val caps=manager.getNetworkCapabilities(active)
            if(!allowed(caps))return null
            val props=manager.getLinkProperties(active) ?: return null
            from(active,props,caps!!.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        }catch(_:Exception){null} }
        private fun from(network: Network, props: LinkProperties, wifi: Boolean): ReceiverLan? { return try {
            val name=props.interfaceName ?: return null
            val index=NetworkInterface.getByName(name)?.index ?: return null
            if(index<=0)return null
            val all4=props.linkAddresses.filter { it.address is Inet4Address }
            if(all4.size!=1)return null
            val v4=all4.single()
            if(!v4.address.isSiteLocalAddress || v4.prefixLength !in 8..30)return null
            val link6=props.linkAddresses.filter { it.address is Inet6Address && it.address.isLinkLocalAddress }
            if(link6.size>1)return null
            val v6=link6.singleOrNull()
            if(v6!=null){
                val address=v6.address as Inet6Address
                if(v6.prefixLength!=64 || address.scopeId!=0 && address.scopeId!=index)return null
            }
            // Global/ULA IPv6 addresses are not listened on, even if mDNS advertises them.
            ReceiverLan(network,name,index,wifi,v4.address.address,v4.prefixLength,v6?.address?.address,v6?.prefixLength?:0)
        }catch(_:Exception){null} }
    }
}

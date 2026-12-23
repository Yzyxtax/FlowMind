package com.flowmind.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowmind.engine.Workflow.Problem;
import java.net.*;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.*;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

@Component
public final class SafeTransport implements HttpRequestNode.Transport {
    private static final int MAX_SIZE=1024*1024;

    // Fail closed for special-use networks, including transition and metadata addresses.
    static boolean external(InetAddress address) {
        if(address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] ip=address.getAddress();
        int a=ip[0]&255,b=ip[1]&255,c=ip[2]&255;
        if(ip.length==16) {
            int prefix=(c<<8)|(ip[3]&255);
            return (a&224)==32 && !(a==32 && (b==2 || b==1 && (prefix<512 || prefix==0xdb8)))
                    && !(a==63 && b==255 && c<16);
        }
        return a!=0 && a<224 && !(a==100 && b>=64 && b<=127)
                && !(a==192 && (b==0 && (c==0||c==2) || b==88 && c==99))
                && !(a==198 && (b==18 || b==19 || b==51 && c==100))
                && !(a==203 && b==0 && c==113)
                && !address.getHostAddress().equals("168.63.129.16");
    }

    static DnsResolver pin(String host,InetAddress[] addresses) {
        if(addresses.length==0) throw denied();
        for(var ip:addresses) if(!external(ip)) throw denied();
        // Connect to one checked address only, retaining the original TLS host and SNI.
        InetAddress selected=addresses[0];
        return new DnsResolver() {
            public InetAddress[] resolve(String name) {
                if(!host.equalsIgnoreCase(name) || Thread.currentThread().isInterrupted()) throw denied();
                return new InetAddress[]{selected};
            }
            public String resolveCanonicalHostname(String name) { return host; }
        };
    }
    private static Problem denied() { return new Problem("HTTP_TARGET_DENIED","目标地址不可访问"); }

    public HttpRequestNode.Reply send(URI uri,String method,JsonNode headers,byte[] body,int timeout) throws Exception {
        String host=uri.getHost();
        if(!"https".equals(uri.getScheme()) || host==null || host.contains("%")) throw denied();
        var dns=pin(host,InetAddress.getAllByName(host));
        if(Thread.currentThread().isInterrupted()) throw denied();
        var limit=Timeout.ofMilliseconds(timeout);
        var manager=PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(dns)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(limit).setSocketTimeout(limit).build()).build();
        try(var client=HttpClients.custom().setConnectionManager(manager).disableRedirectHandling()
                .disableAutomaticRetries().disableCookieManagement().disableContentCompression()
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(limit).build()).build()) {
            var request=new HttpUriRequestBase(method,uri);
            headers.fields().forEachRemaining(e->request.setHeader(e.getKey(),e.getValue().asText()));
            if(body!=null) request.setEntity(new ByteArrayEntity(body,ContentType.APPLICATION_JSON));
            if(Thread.currentThread().isInterrupted()) throw denied();
            return client.execute(request,response->{
                int status=response.getCode();
                var entity=response.getEntity();
                if(status<200 || status>=300) throw new Problem("HTTP_STATUS","业务接口返回 "+status);
                if(entity==null) return new HttpRequestNode.Reply(status,"",new byte[0]);
                try(var stream=entity.getContent()) {
                    byte[] bytes=stream.readNBytes(MAX_SIZE+1);
                    if(bytes.length>MAX_SIZE) {
                        request.cancel();
                        throw new Problem("HTTP_RESPONSE_LIMIT","业务接口响应超过 1 MiB");
                    }
                    String type=entity.getContentType();
                    return new HttpRequestNode.Reply(status,type==null?"":type,bytes);
                }
            });
        }
    }
}

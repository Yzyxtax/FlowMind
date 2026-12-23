package com.flowmind.node;

import java.net.*;
import com.flowmind.engine.Workflow.Problem;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SafeTransportTest {
    @Test void rejectSpecialAndMixedAnswersAndPinHost() throws Exception {
        InetAddress publicIp=InetAddress.getByName("8.8.8.8");
        for(String v:new String[]{"0.0.0.0","127.1","10.1.2.3","172.31.2.3","192.168.1.1","100.100.100.200",
                "169.254.169.254","168.63.129.16","198.18.0.1","224.0.0.1","::1","fc00::1","fe80::1",
                "::ffff:127.0.0.1","64:ff9b::1","2002:7f00:1::","2001:db8::1"}) {
            var ip=InetAddress.getByName(v);
            assertFalse(SafeTransport.external(ip),v);
            assertThrows(Problem.class,()->SafeTransport.pin("example.org",new InetAddress[]{publicIp,ip}));
        }
        var dns=SafeTransport.pin("example.org",new InetAddress[]{publicIp});
        assertArrayEquals(new InetAddress[]{publicIp},dns.resolve("example.org"));
        assertThrows(Problem.class,()->dns.resolve("other.example.org"));
        assertThrows(Problem.class,()->new SafeTransport().send(URI.create("https://127.0.0.1/"),"GET",null,null,500));
    }
}

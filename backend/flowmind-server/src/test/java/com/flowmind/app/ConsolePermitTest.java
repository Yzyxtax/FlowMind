package com.flowmind.app;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.flowmind.common.Result.Failure;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConsolePermitTest {
    @Test void m95SingleUseAndScope(){
        var input=new ConsoleCalls.ConsoleInput(2,JsonNodeFactory.instance.objectNode(),"blocking");
        var p=new ConsoleCalls.Permit(1,3,input,0);
        assertThrows(Failure.class,()->p.consume(2,3,2,input,1));
        assertThrows(Failure.class,()->p.consume(1,4,2,input,1));
        assertThrows(Failure.class,()->p.consume(1,3,3,input,1));
        assertThrows(Failure.class,()->p.consume(1,3,2,new ConsoleCalls.ConsoleInput(2,input.inputs(),"blocking"),1));
        p.consume(1,3,2,input,1);
        assertThrows(Failure.class,()->p.consume(1,3,2,input,2));
        var expired=new ConsoleCalls.Permit(1,3,input,0);
        assertThrows(Failure.class,()->expired.consume(1,3,2,input,30_000_000_000L));
    }
}

package com.flowmind;

import com.flowmind.ai.ModelRegistry;
import com.flowmind.common.Result.Failure;
import com.flowmind.server.ModelLifecycle;
import com.flowmind.server.Models;
import com.flowmind.system.Accounts;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GovernanceTest {
    @Test void rejectsEquivalentInstantsAndDeadlineBeforeWriting(){
        var registry=new ModelRegistry(null,null,null,null,List.of());
        var at=OffsetDateTime.now().plusHours(1);
        assertThrows(Failure.class,()->registry.change(1,ModelRegistry.Action.SCHEDULE,0,
                at.plusHours(1),"停用",null,List.of(at,at.withOffsetSameInstant(ZoneOffset.UTC))));
        assertThrows(Failure.class,()->registry.change(1,ModelRegistry.Action.SCHEDULE,0,
                at,"停用",null,List.of(at)));
        assertThrows(Failure.class,()->registry.change(1,ModelRegistry.Action.DISABLE,0,
                null,"停用",null,List.of(at)));
    }

    @Test void checksAdminBeforeImpactAndRequiresCompletePrice(){
        var accounts=mock(Accounts.class);
        var lifecycle=mock(ModelLifecycle.class);
        var models=new Models(accounts,null,lifecycle);
        assertThrows(Failure.class,()->models.price(1,new Models.Price(null,"CNY",1000)));
        when(accounts.admin()).thenThrow(new Failure(40301,"无权限"));
        assertThrows(Failure.class,()->models.impact(1));
        assertThrows(Failure.class,()->models.price(1,new Models.Price(null,null,null)));
        verifyNoInteractions(lifecycle);
    }
}

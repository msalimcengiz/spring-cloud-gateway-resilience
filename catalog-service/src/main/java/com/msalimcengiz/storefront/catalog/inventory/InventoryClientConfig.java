package com.msalimcengiz.storefront.catalog.inventory;

import com.msalimcengiz.storefront.inventory.v1.InventoryGrpc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GrpcChannelFactory;

@Configuration
class InventoryClientConfig {

    /** One HTTP/2 channel for the whole service; the address is spring.grpc.client.channel.inventory.target. */
    @Bean
    InventoryGrpc.InventoryBlockingStub inventoryStub(GrpcChannelFactory channels) {
        return InventoryGrpc.newBlockingStub(channels.createChannel("inventory"));
    }
}

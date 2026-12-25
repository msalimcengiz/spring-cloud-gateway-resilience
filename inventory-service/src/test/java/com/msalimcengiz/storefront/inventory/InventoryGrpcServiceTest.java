package com.msalimcengiz.storefront.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.msalimcengiz.storefront.inventory.v1.InventoryGrpc;
import com.msalimcengiz.storefront.inventory.v1.StockRequest;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The service behind a real gRPC channel (in-process transport: same marshalling and status codes, no socket). */
class InventoryGrpcServiceTest {

    private final Faults faults = new Faults();
    private Server server;
    private ManagedChannel channel;
    private InventoryGrpc.InventoryBlockingStub stub;

    @BeforeEach
    void start() throws Exception {
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).directExecutor().addService(new InventoryGrpcService(faults)).build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        stub = InventoryGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void a_sku_always_has_the_same_stock() {
        var first = stub.getStock(StockRequest.newBuilder().setSku("KB-100").build());
        var second = stub.getStock(StockRequest.newBuilder().setSku("KB-100").build());

        assertThat(first).isEqualTo(second);
        assertThat(first.getSku()).isEqualTo("KB-100");
        assertThat(first.getAvailable()).isBetween(0, 39);
        assertThat(first.getWarehouse()).isIn("IST-1", "ANK-2", "IZM-1");
    }

    @Test
    void a_blank_sku_is_an_invalid_argument() {
        assertThatThrownBy(() -> stub.getStock(StockRequest.getDefaultInstance()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void when_told_to_be_down_it_answers_unavailable_and_counts_the_request() {
        faults.set(new Faults.Settings(true, null, null));

        assertThatThrownBy(() -> stub.getStock(StockRequest.newBuilder().setSku("KB-100").build()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
        assertThat(faults.stats()).isEqualTo(new Faults.Stats(1, 1));
    }
}

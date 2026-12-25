package com.msalimcengiz.storefront.inventory;

import com.msalimcengiz.storefront.inventory.v1.InventoryGrpc;
import com.msalimcengiz.storefront.inventory.v1.StockReply;
import com.msalimcengiz.storefront.inventory.v1.StockRequest;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

/** The gRPC endpoint. Spring gRPC registers every BindableService bean with the server. */
@Service
class InventoryGrpcService extends InventoryGrpc.InventoryImplBase {

    private static final String[] WAREHOUSES = {"IST-1", "ANK-2", "IZM-1"};

    private final Faults faults;

    InventoryGrpcService(Faults faults) {
        this.faults = faults;
    }

    @Override
    public void getStock(StockRequest request, StreamObserver<StockReply> responseObserver) {
        if (request.getSku().isBlank()) {
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription("sku is required").asRuntimeException());
            return;
        }
        if (faults.shouldFail()) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("injected fault").asRuntimeException());
            return;
        }
        int hash = Math.floorMod(request.getSku().hashCode(), 1000);
        responseObserver.onNext(StockReply.newBuilder()
                .setSku(request.getSku())
                .setAvailable(hash % 40) // a stable made-up quantity, sometimes 0
                .setWarehouse(WAREHOUSES[hash % WAREHOUSES.length])
                .build());
        responseObserver.onCompleted();
    }
}

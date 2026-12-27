package ua.obs.nbu.interfaces.grpc;

import com.google.protobuf.Any;
import com.google.rpc.ErrorInfo;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ua.obs.nbu.domain.NbuProblem;

/** Status plus an ErrorInfo reason under domain obs.nbu.v1. */
public final class GrpcErrors {
    private static final Logger LOG = LoggerFactory.getLogger(GrpcErrors.class);

    private GrpcErrors() { }

    public static StatusRuntimeException failure(Status status, String reason, String message) {
        var details = ErrorInfo.newBuilder().setDomain("obs.nbu.v1").setReason(reason).build();
        return StatusProto.toStatusRuntimeException(com.google.rpc.Status.newBuilder()
                .setCode(status.getCode().value()).setMessage(message).addDetails(Any.pack(details)).build());
    }

    public static StatusRuntimeException translate(RuntimeException error) {
        if (error instanceof StatusRuntimeException grpc) return grpc;
        if (error instanceof NbuProblem problem) {
            if (problem.kind() == NbuProblem.Kind.UNAVAILABLE)
                LOG.warn("National Bank unavailable: {}", problem.getCause() == null ? "unknown" : problem.getCause().getClass().getSimpleName());
            if (problem.kind() == NbuProblem.Kind.REJECTED) LOG.error("National Bank data rejected: {}", problem.code());
            return switch (problem.kind()) {
                case INVALID_REQUEST -> failure(Status.INVALID_ARGUMENT, problem.code(), "Invalid request");
                case NOT_FOUND -> failure(Status.NOT_FOUND, problem.code(), "Not published by the National Bank");
                case UNAVAILABLE -> failure(Status.UNAVAILABLE, problem.code(), "National Bank unavailable");
                case REJECTED -> failure(Status.FAILED_PRECONDITION, problem.code(), "National Bank data failed validation");
            };
        }
        LOG.error("NBU adapter operation failed: {}", error.getClass().getName());
        return failure(Status.INTERNAL, "NBU_OPERATION_FAILED", "Operation failed");
    }
}

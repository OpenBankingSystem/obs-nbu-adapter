package ua.obs.nbu.interfaces.grpc;

import io.grpc.stub.StreamObserver;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.springframework.grpc.server.service.GrpcService;
import ua.obs.nbu.api.v1.Directory;
import ua.obs.nbu.api.v1.DirectoryEntry;
import ua.obs.nbu.api.v1.DirectoryInfo;
import ua.obs.nbu.api.v1.GetDirectoryRequest;
import ua.obs.nbu.api.v1.GetOfficialRatesRequest;
import ua.obs.nbu.api.v1.ListDirectoriesRequest;
import ua.obs.nbu.api.v1.ListDirectoriesResponse;
import ua.obs.nbu.api.v1.NbuDataServiceGrpc;
import ua.obs.nbu.api.v1.OfficialRate;
import ua.obs.nbu.application.Directories;
import ua.obs.nbu.application.OfficialRates;
import ua.obs.nbu.domain.NbuProblem;

@GrpcService
public class NbuDataGrpcService extends NbuDataServiceGrpc.NbuDataServiceImplBase {
    private final OfficialRates rates;
    private final Directories directories;

    public NbuDataGrpcService(OfficialRates rates, Directories directories) { this.rates = rates; this.directories = directories; }

    @Override public void getOfficialRates(GetOfficialRatesRequest request, StreamObserver<ua.obs.nbu.api.v1.OfficialRates> observer) {
        Calls.respond(observer, () -> {
            var date = date(request.getDate());
            var response = ua.obs.nbu.api.v1.OfficialRates.newBuilder().setDate(date.toString());
            for (var rate : rates.on(date)) response.addRates(OfficialRate.newBuilder().setCurrency(rate.currency())
                    .setNumericCode(rate.numericCode()).setName(rate.name()).setUahPerUnit(rate.uahPerUnit().toPlainString()));
            return response.build();
        });
    }

    @Override public void listDirectories(ListDirectoriesRequest request, StreamObserver<ListDirectoriesResponse> observer) {
        Calls.respond(observer, () -> {
            var response = ListDirectoriesResponse.newBuilder();
            for (var directory : directories.list()) {
                var info = DirectoryInfo.newBuilder().setCode(directory.code()).setName(directory.name());
                if (directory.revision() != null) info.setRevision(directory.revision());
                response.addDirectories(info);
            }
            return response.build();
        });
    }

    @Override public void getDirectory(GetDirectoryRequest request, StreamObserver<Directory> observer) {
        Calls.respond(observer, () -> {
            var directory = directories.get(request.getCode());
            var response = Directory.newBuilder().setCode(directory.code()).addAllKeyFields(directory.keyFields());
            for (var entry : directory.entries()) response.addEntries(DirectoryEntry.newBuilder().setCode(entry.code())
                    .setName(entry.name()).putAllAttributes(entry.attributes()));
            return response.build();
        });
    }

    private static LocalDate date(String value) {
        try {
            var date = LocalDate.parse(value);
            if (date.toString().equals(value)) return date;
        } catch (DateTimeParseException malformed) { /* reported below */ }
        throw NbuProblem.invalid("INVALID_RATE_DATE");
    }
}

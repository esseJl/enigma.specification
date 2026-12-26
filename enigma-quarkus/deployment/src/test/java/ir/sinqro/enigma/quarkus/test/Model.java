package ir.sinqro.enigma.quarkus.test;

import ir.sinqro.enigma.annotation.DtoMapper;
import ir.sinqro.enigma.annotation.IgnoreMapping;
import ir.sinqro.enigma.quarkus.QueryService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Transient;

import java.net.URI;

final class Model {

    private Model() {
    }

    @Entity(name = "Site")
    public static class Site {
        @Id
        public Long id;
        public URI address;
        @Transient
        public String status;

        public Site() {
        }

        Site(long id, String address) {
            this.id = id;
            this.address = URI.create(address);
        }
    }

    @DtoMapper(Site.class)
    public record SiteDto(Long id, URI address, @IgnoreMapping String status) {
    }

    @ApplicationScoped
    static class SiteService extends QueryService<Site, Long, SiteDto> {
        SiteService() {
            super(SiteDto.class);
        }
    }
}

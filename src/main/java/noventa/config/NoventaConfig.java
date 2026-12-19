package noventa.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import noventa.adapter.persistence.SqliteEventStore;
import noventa.application.RecordEventService;
import noventa.application.port.inbound.RecordEvent;
import noventa.application.port.outbound.EventStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

@Configuration
class NoventaConfig {
  @Bean
  DataSource dataSource(@Value("${noventa.events-db}") String eventsDb) throws IOException {
    Path path = Path.of(eventsDb);
    Path parent = path.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    SQLiteDataSource dataSource = new SQLiteDataSource();
    dataSource.setUrl("jdbc:sqlite:" + path.toAbsolutePath());
    return dataSource;
  }

  @Bean
  JdbcTemplate jdbcTemplate(DataSource dataSource) {
    return new JdbcTemplate(dataSource);
  }

  @Bean
  SqliteEventStore eventStore(JdbcTemplate jdbc, DataSource dataSource) {
    SqliteEventStore store = new SqliteEventStore(jdbc, dataSource);
    store.init();
    return store;
  }

  @Bean
  RecordEvent recordEvent(EventStore store) {
    return new RecordEventService(store);
  }
}

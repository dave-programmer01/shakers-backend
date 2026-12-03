package dev.dave.shakers.users;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class UserRepositoryTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Autowired
    private UserRepository userRepository;

    @Test
    void findByEmailReturnsSavedUser() {
        userRepository.save(new User("David@Test.edu"));

        assertThat(userRepository.findByEmail(User.normalizeEmail("David@Test.edu")))
                .hasValueSatisfying(user -> {
                    assertThat(user.getRole()).isEqualTo(Role.USER);
                    assertThat(user.getCreatedAt()).isNotNull();
                });
    }

    @Test
    void duplicateEmailIsRejected() {
        userRepository.saveAndFlush(new User("david@test.edu"));

        // saveAndFlush forces the insert now; save could defer it past the assertion
        assertThatThrownBy(() -> userRepository.saveAndFlush(new User("david@test.edu")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void existsByUsernameIgnoresCase() {
        User user = new User("mike@test.edu");
        user.setUsername("Mike");
        userRepository.save(user);

        assertThat(userRepository.existsByUsernameIgnoreCase("mike")).isTrue();
    }
}

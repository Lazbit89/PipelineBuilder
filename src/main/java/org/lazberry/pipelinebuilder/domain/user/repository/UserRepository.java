package org.lazberry.pipelinebuilder.domain.user.repository;

import lombok.NonNull;
import org.lazberry.pipelinebuilder.domain.user.domain.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

@SuppressWarnings("NullableProblems")
public interface UserRepository extends JpaRepository<User, Long> {
	Optional<User> findByGithubId(@NonNull Long githubId);
}

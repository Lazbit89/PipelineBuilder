package org.lazberry.pipelinebuilder.global.common;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

@Getter
public class ApiResponse<A> {
	private final boolean success;
	private final @NotNull String message;
	private final @Nullable A data;

	public ApiResponse(boolean success, String message, @Nullable A data) {
		this.success = success;
		this.message = message;
		this.data = data;
	}

	public static <A> ApiResponse<A> success(@NotNull String message, @Nullable A data) {
		return new ApiResponse<>(true, message, data);
	}

	public static <A> ApiResponse<A> success(@NotNull String message) {
		return new ApiResponse<>(true, message, null);
	}

	public static <A> ApiResponse<A> error(@NotNull String message) {
		return new ApiResponse<>(false, message, null);
	}
}

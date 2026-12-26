package com.tmw.backend;

import com.tmw.backend.testinfra.PostgresContainerBase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class BackendApplicationTests extends PostgresContainerBase {

	@Test
	void contextLoads() {
	}

}

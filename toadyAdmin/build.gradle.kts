plugins {
	id("com.diffplug.spotless") version "7.2.1"
	kotlin("jvm") version "1.9.25"
	kotlin("plugin.spring") version "1.9.25"
	// plugin.jpa: @Entity 클래스에 JPA가 쓰는 빈 생성자를 만들어 준다. kapt: QueryDSL Q클래스(QUser 등)를 컴파일 때 만든다.
	kotlin("plugin.jpa") version "1.9.25"
	kotlin("kapt") version "1.9.25"
	id("org.springframework.boot") version "3.5.16"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.toady"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

kotlin {
	compilerOptions {
		// null 안전성 어노테이션을 엄격하게 해석한다(Spring의 @Nullable 반환값을 Kotlin 타입에 반영).
		freeCompilerArgs.addAll("-Xjsr305=strict")
	}
}

val querydslVersion = "6.12"

// JPA 엔티티는 Hibernate가 지연 로딩용 하위 클래스를 만들 수 있게 열어 둔다(Kotlin 클래스는 기본이 final).
allOpen {
	annotation("jakarta.persistence.Entity")
	annotation("jakarta.persistence.MappedSuperclass")
	annotation("jakarta.persistence.Embeddable")
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-web")
	implementation("org.springframework.boot:spring-boot-starter-thymeleaf")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	// QueryDSL: 조건이 바뀌는 조회(검색·필터·집계)를 문자열 SQL 대신 타입이 있는 코드로 쓴다. 원래 querydsl 5.x가 멈춰 OpenFeign 유지 판을 쓴다.
	implementation("io.github.openfeign.querydsl:querydsl-jpa:$querydslVersion")
	kapt("io.github.openfeign.querydsl:querydsl-apt:$querydslVersion:jpa")
	kapt("jakarta.persistence:jakarta.persistence-api")
	implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
	implementation("org.jetbrains.kotlin:kotlin-reflect")
	runtimeOnly("org.mariadb.jdbc:mariadb-java-client")
	// 로컬 실행에서만 쓴다: 코틀린을 다시 빌드하면 앱을 자동으로 재시작한다. developmentOnly라 배포 jar(bootJar)에는 들어가지 않는다.
	developmentOnly("org.springframework.boot:spring-boot-devtools")

	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.security:spring-security-test")
	testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testRuntimeOnly("com.h2database:h2")
}

tasks.withType<Test> {
	useJUnitPlatform()
	jvmArgs("-Xshare:off")
	testLogging {
		events("passed", "skipped", "failed")
		exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
	}
}

// 코드 모양(들여쓰기·띄어쓰기·줄바꿈)을 한 가지로 맞춘다. 정리는 ./gradlew spotlessApply, 확인은 ./gradlew spotlessCheck.
// 빌드·테스트(check)에는 묶지 않는다(모양 차이로 배포가 멈추지 않게).
spotless {
	isEnforceCheck = false
	kotlin {
		target("src/*/kotlin/**/*.kt")
		ktlint().editorConfigOverride(
			mapOf(
				"ktlint_code_style" to "ktlint_official",
				"max_line_length" to "140",
				"ktlint_experimental" to "enabled",
				"ktlint_standard_no-wildcard-imports" to "disabled",
				"ktlint_standard_filename" to "disabled",
				"ktlint_standard_kdoc" to "disabled",
				"ktlint_standard_try-catch-finally-spacing" to "disabled",
				"ktlint_standard_no-consecutive-comments" to "disabled",
				"ktlint_standard_comment-wrapping" to "disabled",
				"ktlint_standard_discouraged-comment-location" to "disabled",
				"ktlint_standard_property-naming" to "disabled",
				"ktlint_standard_function-naming" to "disabled",
			),
		)
		// 한국어 KDoc과 긴 SQL 문자열은 사람이 나눈 줄바꿈을 그대로 둔다(줄 길이 경고만 끈다).
		suppressLintsFor { shortCode = "standard:max-line-length" }
		trimTrailingWhitespace()
		endWithNewline()
	}
}

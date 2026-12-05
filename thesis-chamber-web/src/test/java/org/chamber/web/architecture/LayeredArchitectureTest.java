package org.chamber.web.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.Architectures;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 架构守护（技术方案 §2.3 分层纪律）：
 * - 依赖方向物理单向：web → app → domain；dao/infra 反向实现；
 * - 协议适配层不得触碰持久化细节（Controller 不注入 Mapper）；
 * - MyBatis 构件（@Mapper/@TableName）只允许存在于 dao 层。
 */
@AnalyzeClasses(packages = "org.chamber", importOptions = ImportOption.DoNotIncludeTests.class)
class LayeredArchitectureTest {

    @ArchTest
    static final ArchRule layeredDependencyDirection =
            Architectures.layeredArchitecture().consideringAllDependencies()
                    .layer("Domain").definedBy("org.chamber.domain..")
                    .layer("Dao").definedBy("org.chamber.dao..")
                    .layer("Infra").definedBy("org.chamber.infra..")
                    .layer("App").definedBy("org.chamber.app..")
                    .layer("Web").definedBy("org.chamber.web..")
                    .whereLayer("Web").mayNotBeAccessedByAnyLayer()
                    .whereLayer("App").mayOnlyBeAccessedByLayers("Web")
                    .whereLayer("Infra").mayOnlyBeAccessedByLayers("App", "Web")
                    .whereLayer("Dao").mayOnlyBeAccessedByLayers("Infra", "App", "Web")
                    .whereLayer("Domain").mayOnlyBeAccessedByLayers("Dao", "Infra", "App", "Web")
                    .withOptionalLayers(true)
                    .because("分层依赖必须单向，循环依赖在编译期之后、集成前被拦截");

    /** web 协议适配层不得注入/调用 MyBatis Mapper（数据访问必须经由 app 层服务）。 */
    @ArchTest
    static final ArchRule webMustNotTouchMappers =
            noClasses()
                    .that().resideInAPackage("org.chamber.web..")
                    .should().dependOnClassesThat()
                    .areAnnotatedWith(Mapper.class)
                    .because("Controller 只做协议适配；数据访问必须经由 app 层服务");

    /** @Mapper 接口只允许在 dao 层。 */
    @ArchTest
    static final ArchRule mappersLiveInDao =
            classes().that().areAnnotatedWith(Mapper.class)
                    .should().resideInAPackage("org.chamber.dao..")
                    .because("数据访问细节收敛在 dao 层");

    /** @TableName DO 实体只允许在 dao 层。 */
    @ArchTest
    static final ArchRule entitiesLiveInDao =
            classes().that().areAnnotatedWith(TableName.class)
                    .should().resideInAPackage("org.chamber.dao..")
                    .because("DO 实体属于持久化层，领域对象不得携带表注解");

    /** @RestController 只允许在 web 层。 */
    @ArchTest
    static final ArchRule controllersLiveInWeb =
            classes().that().areAnnotatedWith(RestController.class)
                    .should().resideInAPackage("org.chamber.web..")
                    .because("协议适配收敛在 web 层");
}

package net.ximatai.muyun.spring.dynamic.runtime;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.database.core.metadata.DBInfo;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.CriteriaSqlCompiler;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceTarget;
import net.ximatai.muyun.spring.ability.reference.ReferenceReadObserver;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.security.FieldCryptoProvider;
import net.ximatai.muyun.spring.ability.security.FieldSigner;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.model.standard.StandardTitledEntity;
import net.ximatai.muyun.spring.common.time.PlatformTimeService;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceAffectDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceFilterDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.DynamicQueryOperator;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceLoadDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferencedByDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DynamicEntityServiceReferenceReadTest {
    @AfterEach
    void tearDown() {
        PlatformAbilityRuntime.resetReferenceTargetResolver();
        PlatformAbilityRuntime.resetReferenceReadObserver();
    }

    @Test
    void resolvesPlatformAuditReferencesWithoutBusinessReferenceDeclarations() {
        EntityDefinition entity = new EntityDefinition("task", "test_task", "任务", List.of(FieldDefinition.string("title", "标题")));
        ModuleDefinition module = ModuleDefinition.builder("demo.task", "任务").entities(List.of(entity)).build();
        DynamicRecord record = new DynamicRecord(entity);
        record.setCreatedBy("user-1");
        record.setUpdatedBy("user-1");
        DynamicRecordDao dao = mock(DynamicRecordDao.class);
        when(dao.getEntity()).thenReturn(entity);
        when(dao.query(any(Criteria.class), any(PageRequest.class), any(Sort[].class))).thenReturn(List.of(record));
        ReferenceAbility<?> target = mock(ReferenceAbility.class);
        when(target.declaredProjections(eq(List.of("user-1")), eq(List.of("title")), any()))
                .thenReturn(Map.of("user-1", Map.of("title", "管理员")));
        PlatformAbilityRuntime.configureReferenceTargetResolver(key -> ReferenceTarget.of("iam", "user").equals(key)
                ? java.util.Optional.of(target) : java.util.Optional.empty());
        DynamicEntityService service = new DynamicEntityService(dao, "demo.task", DynamicRecordLifecycle.NONE,
                module, ignored -> null, ignored -> null, null, DynamicFieldValueValidator.NONE,
                FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE, new PlatformTimeService());
        var result = service.list(Criteria.of(), PageRequest.of(1, 20)).getFirst();
        assertThat(result.getValue("createdByTitle")).isEqualTo("管理员");
        assertThat(result.getValue("updatedByTitle")).isEqualTo("管理员");
        assertThat(result.getValue("createdBy")).isEqualTo("user-1");
        verify(target, times(1)).declaredProjections(eq(List.of("user-1")), eq(List.of("title")), any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void shouldBatchDynamicListAndRetainedChildReferenceReadsFromAStaticTarget(boolean retained) {
        EntityDefinition contract = new EntityDefinition("contract", "sales_contract", "合同",
                List.of(FieldDefinition.string("title", "标题")), java.util.Set.of(EntityCapability.REFERENCE));
        EntityDefinition line = new EntityDefinition("line", "sales_line", "明细",
                List.of(FieldDefinition.string("contractId", "合同").column("contract_id")));
        ModuleDefinition module = ModuleDefinition.builder("sales.order", "订单")
                .entities(List.of(contract, line))
                .references(List.of(EntityReferenceDefinition.to("line", "contractId", ReferenceTarget.of("sales.order", "contract"))
                        .withProjection("title", "contractTitle")
                        .withProjection("title", "contractName")))
                .build();
        DynamicRecord first = new DynamicRecord(line).setValue("contractId", "contract-1");
        DynamicRecord second = new DynamicRecord(line).setValue("contractId", "contract-2");
        first.setDeleted(retained);
        second.setDeleted(retained);
        DynamicRecordDao sourceDao = mock(DynamicRecordDao.class);
        when(sourceDao.getEntity()).thenReturn(line);
        when(sourceDao.query(any(Criteria.class), any(PageRequest.class), any(Sort[].class)))
                .thenReturn(List.of(first, second));

        @SuppressWarnings("unchecked")
        ReferenceAbility targetAbility = mock(ReferenceAbility.class);
        when(targetAbility.declaredProjections(eq(List.of("contract-1", "contract-2")), eq(List.of("title")), any()))
                .thenReturn(Map.of("contract-1", Map.of("title", "合同一"),
                        "contract-2", Map.of("title", "合同二")));
        PlatformAbilityRuntime.configureReferenceTargetResolver(target ->
                ReferenceTarget.of("sales.order", "contract").equals(target)
                        ? java.util.Optional.of(targetAbility)
                        : java.util.Optional.empty());

        DynamicEntityService service = new DynamicEntityService(sourceDao, "sales.order", DynamicRecordLifecycle.NONE,
                module, ignored -> { throw new IllegalStateException("relations are not used"); },
                ignored -> { throw new IllegalStateException("target is static"); }, null, DynamicFieldValueValidator.NONE,
                FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE, new PlatformTimeService());

        List<DynamicRecord> records = retained ? service.selectDeletedChildRows(Criteria.of())
                : service.list(Criteria.of(), PageRequest.of(1, 20));

        assertThat(records).extracting(record -> record.getValue("contractTitle"))
                .containsExactly("合同一", "合同二");
        verify(targetAbility, times(1)).declaredProjections(eq(List.of("contract-1", "contract-2")), eq(List.of("title")), any());
    }

    @Test
    void shouldBatchDynamicListReferenceReadsByRecordIdDespiteConfiguredCandidateKey() {
        ReferenceTarget target = ReferenceTarget.of("education", "student");
        EntityDefinition line = new EntityDefinition("line", "exam_line", "考试明细", List.of(
                FieldDefinition.string("studentId", "学生").column("student_id")));
        EntityReferenceDefinition definition = EntityReferenceDefinition.to("line", "studentId", target)
                .withProjection("displayName", "studentName")
                .withRuntimeConfig("studentNo", "displayName", null, null, java.util.Set.of());
        ModuleDefinition module = ModuleDefinition.builder("education.exam", "考试")
                .entities(List.of(line)).references(List.of(definition)).build();
        DynamicRecord first = new DynamicRecord(line).setValue("studentId", "student-1");
        DynamicRecord second = new DynamicRecord(line).setValue("studentId", "student-2");
        DynamicRecordDao sourceDao = mock(DynamicRecordDao.class);
        when(sourceDao.getEntity()).thenReturn(line);
        when(sourceDao.query(any(Criteria.class), any(PageRequest.class), any(Sort[].class)))
                .thenReturn(List.of(first, second));
        @SuppressWarnings("unchecked") ReferenceAbility<?> student = mock(ReferenceAbility.class);
        doReturn(StandardTitledEntity.class).when(student).modelClass();
        when(student.declaredProjections(eq(List.of("student-1", "student-2")), eq(List.of("displayName")), any()))
                .thenReturn(Map.of("student-1", Map.of("displayName", "张三"),
                        "student-2", Map.of("displayName", "李四")));
        when(student.referenceFacts(eq(List.of("student-1")), any())).thenReturn(Map.of("student-1", Map.of()));
        PlatformAbilityRuntime.configureReferenceTargetResolver(reference -> target.equals(reference)
                ? java.util.Optional.of(student) : java.util.Optional.empty());
        DynamicEntityService service = new DynamicEntityService(sourceDao, "education.exam", DynamicRecordLifecycle.NONE,
                module, ignored -> { throw new IllegalStateException("relations are not used"); },
                ignored -> { throw new net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionException("static target"); },
                null, DynamicFieldValueValidator.NONE, FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE,
                new PlatformTimeService());

        List<DynamicRecord> records = service.list(Criteria.of(), PageRequest.of(1, 20));
        service.beforeInsert(new DynamicRecord(line).setValue("studentId", "student-1"));

        assertThat(records).extracting(record -> record.getValue("studentName")).containsExactly("张三", "李四");
        verify(student).declaredProjections(eq(List.of("student-1", "student-2")), eq(List.of("displayName")), any());
        verify(student).referenceFacts(eq(List.of("student-1")), any());
    }

    @Test
    void shouldCollectReferenceDependenciesDirectlyByPersistedRecordId() {
        ReferenceTarget target = ReferenceTarget.of("education", "student");
        EntityDefinition line = new EntityDefinition("line", "exam_line", "考试明细", List.of(
                FieldDefinition.string("studentId", "学生").column("student_id")));
        EntityReferenceDefinition definition = EntityReferenceDefinition.to("line", "studentId", target)
                .withRuntimeConfig("studentNo", "displayName", null, null, java.util.Set.of());
        ModuleDefinition module = ModuleDefinition.builder("education.exam", "考试")
                .entities(List.of(line)).references(List.of(definition)).build();
        DynamicRecordDao sourceDao = mock(DynamicRecordDao.class);
        when(sourceDao.getEntity()).thenReturn(line);
        @SuppressWarnings("unchecked") ReferenceAbility<?> student = mock(ReferenceAbility.class);
        PlatformAbilityRuntime.configureReferenceTargetResolver(reference -> target.equals(reference)
                ? java.util.Optional.of(student) : java.util.Optional.empty());
        DynamicEntityService service = new DynamicEntityService(sourceDao, "education.exam", DynamicRecordLifecycle.NONE,
                module, ignored -> { throw new IllegalStateException("relations are not used"); },
                ignored -> { throw new net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionException("static target"); },
                null, DynamicFieldValueValidator.NONE, FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE,
                new PlatformTimeService());

        Map<ReferenceTarget, Set<String>> dependencies = service.collectReferenceIdsByTarget(
                new DynamicRecord(line).setValue("studentId", "student-record-17"));

        assertThat(dependencies).containsEntry(target, Set.of("student-record-17"));
        verifyNoInteractions(student);
    }

    @Test
    void shouldResolveAndValidateDynamicReferenceThroughStaticReferenceAbility() {
        ReferenceTarget target = ReferenceTarget.of("education", "student");
        EntityDefinition line = new EntityDefinition("line", "exam_line", "考试明细",
                List.of(
                        FieldDefinition.string("studentId", "学生").column("student_id"),
                        FieldDefinition.string("studentNoSnapshot", "学生学号").column("student_no_snapshot")
                ));
        ModuleDefinition module = ModuleDefinition.builder("education.exam", "考试")
                .entities(List.of(line))
                .references(List.of(EntityReferenceDefinition.to("line", "studentId", target)
                        .withProjection("studentNo", "studentNo")
                        .withCandidateSubtitleProjection("title")
                        .withInteractionRules(List.of(), List.of(
                                new EntityReferenceAffectDefinition("studentNo", "studentNoSnapshot")))))
                .build();
        DynamicRecordDao sourceDao = mock(DynamicRecordDao.class);
        when(sourceDao.getEntity()).thenReturn(line);
        @SuppressWarnings("unchecked") ReferenceAbility<?> student = mock(ReferenceAbility.class);
        doReturn(StandardTitledEntity.class).when(student).modelClass();
        when(student.referenceOptions(any(Criteria.class), any(PageRequest.class)))
                .thenAnswer(invocation -> PageResult.of(List.of(new net.ximatai.muyun.spring.ability.reference.ReferenceOption(
                                "student-1", "张三")),
                        1, invocation.getArgument(1)));
        when(student.projections(List.of("student-1"), List.of("studentNo")))
                .thenReturn(Map.of("student-1", Map.of("studentNo", "S-001")));
        when(student.projections(List.of("student-1"), List.of("title")))
                .thenReturn(Map.of("student-1", Map.of("title", "工程学院")));
        when(student.referenceFacts(eq(List.of("student-1")), any())).thenReturn(Map.of("student-1", Map.of()));
        when(student.titles(List.of("missing"))).thenReturn(Map.of());
        PlatformAbilityRuntime.configureReferenceTargetResolver(reference -> target.equals(reference)
                ? java.util.Optional.of(student) : java.util.Optional.empty());
        DynamicEntityService service = new DynamicEntityService(sourceDao, "education.exam", DynamicRecordLifecycle.NONE,
                module, ignored -> { throw new IllegalStateException("relations are not used"); },
                ignored -> { throw new net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionException("static target"); },
                null, DynamicFieldValueValidator.NONE, FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE,
                new PlatformTimeService());

        DynamicReferenceResolveResponse response = service.resolveReference("studentId",
                DynamicReferenceResolveRequest.query("张三"));

        assertThat(response.options()).singleElement().satisfies(option -> {
            assertThat(option.id()).isEqualTo("student-1");
            assertThat(option.title()).isEqualTo("张三");
            assertThat(option.subtitle()).isEqualTo("工程学院");
            assertThat(option.projections()).containsEntry("studentNo", "S-001");
            assertThat(option.affectPatch()).containsEntry("studentNoSnapshot", "S-001");
        });
        DynamicReferenceResolveResponse compactResponse = service.resolveReference("studentId",
                DynamicReferenceResolveRequest.query("张三").withoutProjections());
        assertThat(compactResponse.options()).singleElement().satisfies(option -> {
            assertThat(option.projections()).isEmpty();
            assertThat(option.subtitle()).isEqualTo("工程学院");
            assertThat(option.affectPatch()).containsEntry("studentNoSnapshot", "S-001");
        });
        service.beforeInsert(new DynamicRecord(line).setValue("studentId", "student-1"));
        assertThatThrownBy(() -> service.beforeInsert(new DynamicRecord(line).setValue("studentId", "missing")))
                .isInstanceOf(net.ximatai.muyun.spring.common.exception.PlatformException.class)
                .hasMessageContaining("所选关联记录不存在或已删除");
        var searchedCriteria = org.mockito.ArgumentCaptor.forClass(Criteria.class);
        verify(student, times(2)).referenceOptions(searchedCriteria.capture(), any(PageRequest.class));
        var searchSql = new CriteriaSqlCompiler().compile(searchedCriteria.getAllValues().getFirst(),
                field -> field, DBInfo.Type.POSTGRESQL);
        assertThat(searchSql.getParams()).containsValue("%张三%").containsValue("张三");
        verify(student, times(2)).projections(List.of("student-1"), List.of("studentNo"));
        verify(student).referenceFacts(eq(List.of("student-1")), any());
    }

    @Test
    void shouldReportStaticBusinessKeyMatchWhileReturningTheTargetRecordId() {
        ReferenceTarget target = ReferenceTarget.of("education", "student");
        EntityDefinition line = new EntityDefinition("line", "exam_line", "考试明细", List.of(
                FieldDefinition.string("studentId", "学生").column("student_id")));
        EntityReferenceDefinition definition = EntityReferenceDefinition.to("line", "studentId", target)
                .withRuntimeConfig("studentNo", "displayName", null, null, java.util.Set.of());
        ModuleDefinition module = ModuleDefinition.builder("education.exam", "考试")
                .entities(List.of(line)).references(List.of(definition)).build();
        DynamicRecordDao sourceDao = mock(DynamicRecordDao.class);
        when(sourceDao.getEntity()).thenReturn(line);
        @SuppressWarnings("unchecked") ReferenceAbility<?> student = mock(ReferenceAbility.class);
        when(student.referenceOptions(eq(definition.plan()), any(Criteria.class), any(PageRequest.class)))
                .thenAnswer(invocation -> PageResult.of(List.of(
                                new net.ximatai.muyun.spring.ability.reference.ReferenceOption(
                                        "student-record-1", "张三")),
                        1, invocation.getArgument(2)));
        when(student.projections(List.of("student-record-1"), List.of("studentNo")))
                .thenReturn(Map.of("student-record-1", Map.of("studentNo", "S-001")));
        PlatformAbilityRuntime.configureReferenceTargetResolver(reference -> target.equals(reference)
                ? java.util.Optional.of(student) : java.util.Optional.empty());
        DynamicEntityService service = new DynamicEntityService(sourceDao, "education.exam", DynamicRecordLifecycle.NONE,
                module, ignored -> { throw new IllegalStateException("relations are not used"); },
                ignored -> { throw new net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionException("static target"); },
                null, DynamicFieldValueValidator.NONE, FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE,
                new PlatformTimeService());

        DynamicReferenceResolveResponse response = service.resolveReference("studentId",
                DynamicReferenceResolveRequest.query("S-001"));

        assertThat(response.options()).singleElement().satisfies(option -> {
            assertThat(option.id()).isEqualTo("student-record-1");
            assertThat(option.matchedBy()).isEqualTo(DynamicReferenceMatchMode.KEY);
            assertThat(option.title()).isEqualTo("张三");
        });
        verify(student).projections(List.of("student-record-1"), List.of("studentNo"));
    }

    @Test
    void shouldApplyCandidateCriteriaBeforeResolvingStaticReferenceTarget() {
        ReferenceTarget target = ReferenceTarget.of("education", "student");
        EntityDefinition line = new EntityDefinition("line", "exam_line", "考试明细", List.of(
                FieldDefinition.string("studentId", "学生").column("student_id"),
                FieldDefinition.string("department", "院系")
        ));
        ModuleDefinition module = ModuleDefinition.builder("education.exam", "考试")
                .entities(List.of(line))
                .references(List.of(EntityReferenceDefinition.to("line", "studentId", target)
                        .withInteractionRules(List.of(new EntityReferenceFilterDefinition(
                                "department", "departmentCode", DynamicQueryOperator.EQ)), List.of())))
                .build();
        @SuppressWarnings("unchecked") ReferenceAbility<?> student = mock(ReferenceAbility.class);
        doReturn(StandardTitledEntity.class).when(student).modelClass();
        AtomicReference<Criteria> captured = new AtomicReference<>();
        when(student.referenceOptions(any(Criteria.class), any(PageRequest.class))).thenAnswer(invocation -> {
            captured.set(invocation.getArgument(0));
            return PageResult.of(List.of(new net.ximatai.muyun.spring.ability.reference.ReferenceOption(
                    "student-1", "张三")), 1, invocation.getArgument(1));
        });
        PlatformAbilityRuntime.configureReferenceTargetResolver(reference -> target.equals(reference)
                ? java.util.Optional.of(student) : java.util.Optional.empty());
        @SuppressWarnings("unchecked") IDatabaseOperations<Object> operations = mock(IDatabaseOperations.class);
        DynamicRecordService service = new DynamicRecordService(new DynamicRecordRuntime(operations).register(module));

        service.resolveReference("education.exam", "line", "studentId",
                DynamicReferenceResolveRequest.query("张三").withFormValues(Map.of("department", "math")));

        var compiled = new CriteriaSqlCompiler().compile(captured.get(), field -> field, DBInfo.Type.POSTGRESQL);
        assertThat(compiled.getSql()).contains("\"departmentCode\" =");
        assertThat(compiled.getParams()).containsValue("math");
        assertThat(compiled.getParams()).containsValue("%张三%");
        verify(student).referenceOptions(any(Criteria.class), any(PageRequest.class));
    }

    @Test
    void shouldLoadDynamicReferencePathAcrossTypedHops() {
        EntityDefinition line = new EntityDefinition("line", "sales_line", "明细",
                List.of(FieldDefinition.string("classroomId", "班级").column("classroom_id")));
        ModuleDefinition module = ModuleDefinition.builder("sales.order", "订单")
                .entities(List.of(line))
                .references(List.of(EntityReferenceDefinition.to("line", "classroomId", "education.school.classroom")))
                .referenceLoads(List.of(new EntityReferenceLoadDefinition("line", "classroomId", "title", "assistantTitle")
                        .withHop(ReferenceTarget.of("education.school", "teacher"), "homeroomTeacherId")
                        .withHop(ReferenceTarget.of("education.school", "student"), "studentAssistantId")))
                .build();
        new ModuleDefinitionValidator().validate(module);
        DynamicRecord record = new DynamicRecord(line).setValue("classroomId", "classroom-1");
        DynamicRecordDao sourceDao = mock(DynamicRecordDao.class);
        when(sourceDao.getEntity()).thenReturn(line);
        when(sourceDao.query(any(Criteria.class), any(PageRequest.class), any(Sort[].class))).thenReturn(List.of(record));

        @SuppressWarnings("unchecked") ReferenceAbility classroom = mock(ReferenceAbility.class);
        @SuppressWarnings("unchecked") ReferenceAbility teacher = mock(ReferenceAbility.class);
        @SuppressWarnings("unchecked") ReferenceAbility student = mock(ReferenceAbility.class);
        when(classroom.declaredProjections(eq(List.of("classroom-1")), eq(List.of("homeroomTeacherId")), any()))
                .thenReturn(Map.of("classroom-1", Map.of("homeroomTeacherId", "teacher-1")));
        when(teacher.declaredProjections(eq(List.of("teacher-1")), eq(List.of("studentAssistantId")), any()))
                .thenReturn(Map.of("teacher-1", Map.of("studentAssistantId", "student-1")));
        when(student.declaredProjections(eq(List.of("student-1")), eq(List.of("title")), any()))
                .thenReturn(Map.of("student-1", Map.of("title", "助理小李")));
        List<ReferenceReadObserver.ProjectionRequest> observations = new java.util.ArrayList<>();
        PlatformAbilityRuntime.configureReferenceReadObserver(observations::add);
        PlatformAbilityRuntime.configureReferenceTargetResolver(target -> switch (target.qualifiedName()) {
            case "education.school.classroom" -> java.util.Optional.of(classroom);
            case "education.school.teacher" -> java.util.Optional.of(teacher);
            case "education.school.student" -> java.util.Optional.of(student);
            default -> java.util.Optional.empty();
        });

        DynamicEntityService service = new DynamicEntityService(sourceDao, "sales.order", DynamicRecordLifecycle.NONE,
                module, ignored -> { throw new IllegalStateException("relations are not used"); },
                ignored -> { throw new IllegalStateException("targets are static"); }, null, DynamicFieldValueValidator.NONE,
                FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE, new PlatformTimeService());

        assertThat(service.list(Criteria.of(), PageRequest.of(1, 20)).getFirst().getValue("assistantTitle"))
                .isEqualTo("助理小李");
        assertThat(observations).extracting(ReferenceReadObserver.ProjectionRequest::target)
                .containsExactly(ReferenceTarget.of("education.school", "classroom"),
                        ReferenceTarget.of("education.school", "teacher"),
                        ReferenceTarget.of("education.school", "student"));
    }

    @Test
    void shouldPopulateDynamicReferencedByCollection() {
        EntityDefinition classroom = new EntityDefinition("classroom", "edu_classroom", "班级",
                List.of(FieldDefinition.titleField().required()), java.util.Set.of(EntityCapability.REFERENCE));
        EntityDefinition member = new EntityDefinition("member", "edu_member", "成员",
                List.of(FieldDefinition.string("classroomId", "班级").column("classroom_id")));
        ModuleDefinition module = ModuleDefinition.builder("education.school", "教学")
                .entities(List.of(classroom, member))
                .references(List.of(EntityReferenceDefinition.to("member", "classroomId", "education.school.classroom")))
                .referencedBys(List.of(new EntityReferencedByDefinition("classroom", "member", "classroomId", "members")))
                .build();
        new ModuleDefinitionValidator().validate(module);
        DynamicRecord firstClassroom = new DynamicRecord(classroom);
        firstClassroom.setId("classroom-1");
        DynamicRecord secondClassroom = new DynamicRecord(classroom);
        secondClassroom.setId("classroom-2");
        DynamicRecord firstMember = new DynamicRecord(member);
        firstMember.setId("member-1");
        firstMember.setValue("classroomId", "classroom-1");
        DynamicRecord secondMember = new DynamicRecord(member);
        secondMember.setId("member-2");
        secondMember.setValue("classroomId", "classroom-2");
        DynamicRecordDao classroomDao = mock(DynamicRecordDao.class);
        when(classroomDao.getEntity()).thenReturn(classroom);
        when(classroomDao.query(any(Criteria.class), any(PageRequest.class), any(Sort[].class)))
                .thenReturn(List.of(firstClassroom, secondClassroom));
        DynamicEntityService memberService = mock(DynamicEntityService.class);
        when(memberService.list(any(Criteria.class))).thenReturn(List.of(firstMember, secondMember));

        DynamicEntityService service = new DynamicEntityService(classroomDao, "education.school", DynamicRecordLifecycle.NONE,
                module, alias -> "member".equals(alias) ? memberService : null,
                ignored -> { throw new IllegalStateException("targets are not read"); }, null, DynamicFieldValueValidator.NONE,
                FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE, new PlatformTimeService());

        List<DynamicRecord> classrooms = service.list(Criteria.of(), PageRequest.of(1, 20));

        assertThat((List<Object>) classrooms.getFirst().getValue("members")).containsExactly(firstMember);
        assertThat((List<Object>) classrooms.get(1).getValue("members")).containsExactly(secondMember);
        verify(memberService, times(1)).list(any(Criteria.class));
    }

    @Test
    void shouldPopulateDynamicReferenceVirtualFieldsOnSelect() {
        EntityDefinition classroom = new EntityDefinition("classroom", "edu_classroom", "班级",
                List.of(FieldDefinition.titleField().required(),
                        FieldDefinition.string("teacherId", "班主任").column("teacher_id")),
                java.util.Set.of(EntityCapability.REFERENCE));
        EntityDefinition teacher = new EntityDefinition("teacher", "edu_teacher", "教师",
                List.of(FieldDefinition.titleField().required(),
                        FieldDefinition.string("assistantId", "助理").column("assistant_id")),
                java.util.Set.of(EntityCapability.REFERENCE));
        EntityDefinition assistant = new EntityDefinition("assistant", "edu_assistant", "助理",
                List.of(FieldDefinition.titleField().required()), java.util.Set.of(EntityCapability.REFERENCE));
        EntityDefinition member = new EntityDefinition("member", "edu_member", "成员",
                List.of(FieldDefinition.string("classroomId", "班级").column("classroom_id")));
        ModuleDefinition module = ModuleDefinition.builder("education.school", "教学")
                .entities(List.of(classroom, teacher, assistant, member))
                .references(List.of(
                        EntityReferenceDefinition.to("member", "classroomId", "education.school.classroom"),
                        EntityReferenceDefinition.to("classroom", "teacherId", "education.school.teacher"),
                        EntityReferenceDefinition.to("teacher", "assistantId", "education.school.assistant")))
                .referenceLoads(List.of(new EntityReferenceLoadDefinition("classroom", "teacherId", "title", "assistantTitle")
                        .withHop(ReferenceTarget.of("education.school", "assistant"), "assistantId")))
                .referencedBys(List.of(new EntityReferencedByDefinition("classroom", "member", "classroomId", "members")))
                .build();
        new ModuleDefinitionValidator().validate(module);
        DynamicRecord record = new DynamicRecord(classroom);
        record.setId("classroom-1");
        record.setValue("teacherId", "teacher-1");
        DynamicRecord memberRecord = new DynamicRecord(member);
        memberRecord.setId("member-1");
        memberRecord.setValue("classroomId", "classroom-1");
        DynamicRecordDao classroomDao = mock(DynamicRecordDao.class);
        when(classroomDao.getEntity()).thenReturn(classroom);
        when(classroomDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(record));
        DynamicEntityService memberService = mock(DynamicEntityService.class);
        when(memberService.list(any(Criteria.class))).thenReturn(List.of(memberRecord));
        @SuppressWarnings("unchecked") ReferenceAbility<?> teacherAbility = mock(ReferenceAbility.class);
        @SuppressWarnings("unchecked") ReferenceAbility<?> assistantAbility = mock(ReferenceAbility.class);
        when(teacherAbility.declaredProjections(eq(List.of("teacher-1")), eq(List.of("assistantId")), any()))
                .thenReturn(Map.of("teacher-1", Map.of("assistantId", "assistant-1")));
        when(assistantAbility.declaredProjections(eq(List.of("assistant-1")), eq(List.of("title")), any()))
                .thenReturn(Map.of("assistant-1", Map.of("title", "助理小李")));
        PlatformAbilityRuntime.configureReferenceTargetResolver(target -> switch (target.qualifiedName()) {
            case "education.school.teacher" -> java.util.Optional.of(teacherAbility);
            case "education.school.assistant" -> java.util.Optional.of(assistantAbility);
            default -> java.util.Optional.empty();
        });
        DynamicEntityService service = new DynamicEntityService(classroomDao, "education.school", DynamicRecordLifecycle.NONE,
                module, alias -> "member".equals(alias) ? memberService : null,
                ignored -> { throw new IllegalStateException("targets are not read"); }, null, DynamicFieldValueValidator.NONE,
                FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE, new PlatformTimeService());

        DynamicRecord selected = service.select("classroom-1");

        assertThat(selected.getValue("assistantTitle")).isEqualTo("助理小李");
        assertThat((List<Object>) selected.getValue("members")).containsExactly(memberRecord);
    }

    @Test
    void shouldRejectDynamicMultiHopReferenceLoadWithManySource() {
        EntityDefinition source = new EntityDefinition("source", "edu_source", "来源",
                List.of(FieldDefinition.string("classroomIds", "班级").column("classroom_ids")));
        EntityDefinition classroom = new EntityDefinition("classroom", "edu_classroom", "班级",
                List.of(FieldDefinition.titleField().required(),
                        FieldDefinition.string("teacherId", "班主任").column("teacher_id")),
                java.util.Set.of(EntityCapability.REFERENCE));
        EntityDefinition teacher = new EntityDefinition("teacher", "edu_teacher", "教师",
                List.of(FieldDefinition.titleField().required()), java.util.Set.of(EntityCapability.REFERENCE));
        ModuleDefinition module = ModuleDefinition.builder("education.school", "教学")
                .entities(List.of(source, classroom, teacher))
                .references(List.of(
                        EntityReferenceDefinition.to("source", "classroomIds", "education.school.classroom").many(),
                        EntityReferenceDefinition.to("classroom", "teacherId", "education.school.teacher")))
                .referenceLoads(List.of(new EntityReferenceLoadDefinition("source", "classroomIds", "title", "teacherTitle")
                        .withHop(ReferenceTarget.of("education.school", "teacher"), "teacherId")))
                .build();

        assertThatThrownBy(() -> new ModuleDefinitionValidator().validate(module))
                .hasMessageContaining("reference load source must have cardinality ONE");
    }
}

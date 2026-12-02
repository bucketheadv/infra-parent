package io.infra.structure.core.support;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link BooleanPair} 单元测试。
 */
class BooleanPairTest {

    @Test
    void shouldBuildSuccessAndFailPairs() {
        BooleanPair<String> ok = BooleanPair.ok("操作成功", "order-1");
        assertThat(ok.isSuccess()).isTrue();
        assertThat(ok.getMsg()).isEqualTo("操作成功");
        assertThat(ok.getData()).isEqualTo("order-1");
        assertThat(ok.toLogString()).isEqualTo("success=true, msg=操作成功, data=order-1");

        BooleanPair<Void> fail = BooleanPair.fail("库存不足");
        assertThat(fail.isSuccess()).isFalse();
        assertThat(fail.getMsg()).isEqualTo("库存不足");
        assertThat(fail.getData()).isNull();
        assertThat(fail.toLogString()).isEqualTo("success=false, msg=库存不足");

        BooleanPair<Void> bareOk = BooleanPair.ok();
        assertThat(bareOk.isSuccess()).isTrue();
        assertThat(bareOk.toLogString()).isEqualTo("success=true");
    }
}

package com.smartedu.smartedu.examination.service;

import org.springframework.stereotype.Component;
import org.thymeleaf.context.IExpressionContext;
import org.thymeleaf.dialect.AbstractDialect;
import org.thymeleaf.dialect.IExpressionObjectDialect;
import org.thymeleaf.expression.IExpressionObjectFactory;

import java.util.Set;

/**
 * Cho phép template dùng ${#questionContent.html(...)} (Thymeleaf 3.1 không cho gọi bean @... trong th:utext).
 * Spring Boot tự thêm mọi bean IDialect vào template engine.
 */
@Component
public class QuestionContentDialect extends AbstractDialect implements IExpressionObjectDialect {

    private static final String NAME = "questionContent";
    private final QuestionContentRenderer renderer;

    public QuestionContentDialect(QuestionContentRenderer renderer) {
        super("Question content");
        this.renderer = renderer;
    }

    @Override
    public IExpressionObjectFactory getExpressionObjectFactory() {
        return new IExpressionObjectFactory() {
            @Override
            public Set<String> getAllExpressionObjectNames() {
                return Set.of(NAME);
            }

            @Override
            public Object buildObject(IExpressionContext context, String expressionObjectName) {
                return NAME.equals(expressionObjectName) ? renderer : null;
            }

            @Override
            public boolean isCacheable(String expressionObjectName) {
                return true;
            }
        };
    }
}

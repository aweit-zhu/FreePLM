package com.freeplm.form;

import com.freeplm.form.FormActionHandler.FormContext;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** 已註冊的內建動作。 */
@Component
class FormActions {

    record HandlerInfo(String code, String label) {
    }

    private final Map<String, FormActionHandler> handlers;

    FormActions(ObjectProvider<FormActionHandler> handlers) {
        this.handlers = handlers.stream().collect(Collectors.toMap(FormActionHandler::code, Function.identity()));
    }

    boolean available(String code, String typeCode) {
        return handlers.containsKey(code) && handlers.get(code).supports(typeCode);
    }

    List<HandlerInfo> list() {
        return handlers.values().stream().map(h -> new HandlerInfo(h.code(), h.label()))
                .sorted(java.util.Comparator.comparing(HandlerInfo::code)).toList();
    }

    void run(String code, FormContext context) {
        FormActionHandler handler = handlers.get(code);
        if (handler == null) {
            throw new IllegalStateException("沒有註冊內建動作 " + code);
        }
        handler.run(context);
    }
}

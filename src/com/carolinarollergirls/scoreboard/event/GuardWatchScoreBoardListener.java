package com.carolinarollergirls.scoreboard.event;

import com.carolinarollergirls.scoreboard.event.ScoreBoardEventProvider.Source;

public class GuardWatchScoreBoardListener extends ConditionalScoreBoardListener<Boolean> {
    <T> GuardWatchScoreBoardListener(ScoreBoardEventProviderImpl<?> targetElement, Value<T> targetProperty,
                                     SourceGetter sourceGetter, Value<T> sourceProperty,
                                     ScoreBoardEventProvider guardElement, Value<Boolean> guardProperty,
                                     boolean readonly) {
        super(guardElement, guardProperty, new ScoreBoardListener() {
            @Override
            public void scoreBoardChange(ScoreBoardEvent<?> event) {
                ScoreBoardEventProvider sourceElement = sourceGetter.get();
                if ((Boolean) event.getValue() && sourceElement != null) {
                    targetElement.set(targetProperty, sourceElement.get(sourceProperty), Source.COPY);
                }
            }
        });
    }
    <T extends ValueWithId> GuardWatchScoreBoardListener(ScoreBoardEventProviderImpl<?> targetElement,
                                                         Child<T> targetProperty, SourceGetter sourceGetter,
                                                         Child<T> sourceProperty, ScoreBoardEventProvider guardElement,
                                                         Value<Boolean> guardProperty, boolean readonly) {
        super(guardElement, guardProperty, new ScoreBoardListener() {
            @Override
            public void scoreBoardChange(ScoreBoardEvent<?> event) {
                ScoreBoardEventProvider sourceElement = sourceGetter.get();
                if ((Boolean) event.getValue() && sourceElement != null) {
                    targetElement.removeAll(targetProperty, Source.COPY);
                    for (T element : sourceElement.getAll(sourceProperty)) {
                        targetElement.add(targetProperty, element, Source.COPY);
                    }
                }
            }
        });
    }
}

import 'dart:async';

import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:material_ui/material_ui.dart';

String _defaultDateRangeText(DateTime start, DateTime end) {
  String format(DateTime date) =>
      '${date.year}-${date.month.toString().padLeft(2, '0')}-${date.day.toString().padLeft(2, '0')}';
  return '${format(start)} 至 ${format(end)}';
}

class SearchFilterOption {
  const SearchFilterOption({
    required this.value,
    required this.label,
    this.hintText,
  });

  final String value;
  final String label;
  final String? hintText;
}

typedef SearchSuggestionsBuilder = FutureOr<Iterable<String>> Function(
  String query,
);

typedef DateRangeTextBuilder = String Function(DateTime start, DateTime end);

class SearchFilterBar extends StatefulWidget {
  const SearchFilterBar({
    super.key,
    required this.onSearch,
    this.controller,
    this.searchTypes,
    this.selectedSearchType,
    this.onTypeChanged,
    this.suggestions,
    this.showDateRange = false,
    this.onDateRangeChanged,
    this.hintText,
    this.onClear,
    this.onChanged,
    this.onSubmitted,
    this.onSelected,
    this.searchEnabled = true,
    this.clearButtonIncludesDateRange = false,
    this.startDate,
    this.endDate,
    this.dateRangeTextBuilder,
    this.dateRangePlaceholder = '选择日期范围',
    this.dateRangeTooltip = '按日期范围搜索',
    this.clearDateRangeTooltip = '清除日期范围',
    this.dateRangeHelpText = '选择日期范围',
    this.firstDate,
    this.lastDate,
    this.wrapInCard = false,
    this.cardElevation = 0,
    this.cardBorderRadius = ThemeStyles.cardBorderRadius,
    this.cardColor,
    this.cardPadding = const EdgeInsets.all(14),
    this.padding = const EdgeInsets.symmetric(vertical: 8),
    this.inputBorderRadius = ThemeStyles.inputBorderRadius,
    this.inputBorderless = false,
    this.fillColor,
  });

  final ValueChanged<String> onSearch;
  final TextEditingController? controller;
  final List<SearchFilterOption>? searchTypes;
  final String? selectedSearchType;
  final ValueChanged<String>? onTypeChanged;
  final SearchSuggestionsBuilder? suggestions;
  final bool showDateRange;
  final ValueChanged<DateTimeRange?>? onDateRangeChanged;
  final String? hintText;
  final VoidCallback? onClear;
  final ValueChanged<String>? onChanged;
  final ValueChanged<String>? onSubmitted;
  final ValueChanged<String>? onSelected;
  final bool searchEnabled;
  final bool clearButtonIncludesDateRange;
  final DateTime? startDate;
  final DateTime? endDate;
  final DateRangeTextBuilder? dateRangeTextBuilder;
  final String dateRangePlaceholder;
  final String dateRangeTooltip;
  final String clearDateRangeTooltip;
  final String dateRangeHelpText;
  final DateTime? firstDate;
  final DateTime? lastDate;
  final bool wrapInCard;
  final double cardElevation;
  final double cardBorderRadius;
  final Color? cardColor;
  final EdgeInsetsGeometry cardPadding;
  final EdgeInsetsGeometry padding;
  final double inputBorderRadius;
  final bool inputBorderless;
  final Color? fillColor;

  @override
  State<SearchFilterBar> createState() => _SearchFilterBarState();

  Widget _build(
    BuildContext context,
    TextEditingController textController,
    FocusNode focusNode,
  ) {
    final theme = Theme.of(context);
    final dark = theme.brightness == Brightness.dark;
    final hasDateRange = startDate != null && endDate != null;
    final rangeLabel = !hasDateRange
        ? ''
        : (dateRangeTextBuilder != null
            ? dateRangeTextBuilder!(startDate!, endDate!)
            : _defaultDateRangeText(startDate!, endDate!));
    final content = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        LayoutBuilder(
          builder: (context, constraints) {
            final searchField = _SearchAutocompleteField(
              controller: textController,
              focusNode: focusNode,
              enabled: searchEnabled,
              hintText: _resolvedHintText(),
              showClearForDateRange:
                  clearButtonIncludesDateRange && hasDateRange,
              suggestions: suggestions,
              inputBorderRadius: inputBorderRadius,
              inputBorderless: inputBorderless,
              fillColor: fillColor,
              onChanged: onChanged ?? onSearch,
              onSubmitted: onSubmitted ?? onSearch,
              onSelected: onSelected ?? onSearch,
              onClear: () => _clearQuery(textController),
            );
            if (searchTypes == null || searchTypes!.isEmpty) return searchField;

            final selector = _buildTypeSelector(context);
            final textScale = MediaQuery.textScalerOf(context).scale(16) / 16;
            if (constraints.maxWidth < 560 * textScale.clamp(1, 1.5)) {
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  searchField,
                  const SizedBox(height: 10),
                  selector,
                ],
              );
            }

            return Row(
              children: [
                Expanded(child: searchField),
                const SizedBox(width: 12),
                SizedBox(width: 190, child: selector),
              ],
            );
          },
        ),
        if (showDateRange && onDateRangeChanged != null) ...[
          const SizedBox(height: 8),
          DateRangeFilter(
            startDate: startDate,
            endDate: endDate,
            textBuilder: dateRangeTextBuilder,
            placeholder: dateRangePlaceholder,
            tooltip: dateRangeTooltip,
            clearTooltip: clearDateRangeTooltip,
            helpText: dateRangeHelpText,
            firstDate: firstDate,
            lastDate: lastDate,
            onChanged: onDateRangeChanged!,
          ),
        ],
        if (textController.text.trim().isNotEmpty || hasDateRange)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                if (textController.text.trim().isNotEmpty)
                  Chip(
                    label: Text(
                      '筛选：${textController.text.trim()}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    labelStyle: TextStyle(color: theme.colorScheme.onSurface),
                    deleteIconColor: theme.colorScheme.onSurface,
                    onDeleted: () => _clearQuery(textController),
                  ),
                if (hasDateRange)
                  Chip(
                    label: Text(
                      '日期：$rangeLabel',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    labelStyle: TextStyle(color: theme.colorScheme.onSurface),
                    deleteIconColor: theme.colorScheme.onSurface,
                    onDeleted: () => onDateRangeChanged?.call(null),
                  ),
              ],
            ),
          ),
      ],
    );

    final padded = Padding(
      padding: wrapInCard ? cardPadding : padding,
      child: content,
    );

    if (!wrapInCard) {
      return padded;
    }

    return Container(
      decoration: BoxDecoration(
        color: cardColor ??
            theme.colorScheme.surface.withValues(alpha: dark ? 0.78 : 0.96),
        borderRadius: BorderRadius.circular(cardBorderRadius),
        border: Border.all(
          color: theme.colorScheme.outlineVariant.withValues(
            alpha: dark ? 0.34 : 0.48,
          ),
        ),
        boxShadow: cardElevation <= 0
            ? null
            : [
                BoxShadow(
                  color: theme.shadowColor.withValues(alpha: 0.08),
                  blurRadius: cardElevation * 4,
                  offset: const Offset(0, 8),
                ),
              ],
      ),
      child: padded,
    );
  }

  void _clearQuery(TextEditingController textController) {
    textController.clear();
    if (onClear != null) {
      onClear!();
    } else {
      onSearch('');
    }
  }

  Widget _buildTypeSelector(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final dark = theme.brightness == Brightness.dark;
    return Container(
      constraints: const BoxConstraints(minHeight: 48),
      padding: const EdgeInsets.symmetric(horizontal: 12),
      decoration: BoxDecoration(
        color: fillColor ??
            scheme.surfaceContainerHighest
                .withValues(alpha: dark ? 0.22 : 0.52),
        borderRadius: BorderRadius.circular(inputBorderRadius),
        border: Border.all(color: scheme.outline),
      ),
      child: DropdownButtonHideUnderline(
        child: DropdownButton<String>(
          value: selectedSearchType,
          isExpanded: true,
          borderRadius: BorderRadius.circular(ThemeStyles.cardBorderRadius),
          onChanged: (value) {
            if (value != null) onTypeChanged?.call(value);
          },
          items: searchTypes!
              .map((option) => DropdownMenuItem<String>(
                    value: option.value,
                    child: Tooltip(
                      message: option.label,
                      excludeFromSemantics: true,
                      child: Text(
                        option.label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: theme.textTheme.bodyMedium?.copyWith(
                          color: scheme.onSurface,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ))
              .toList(),
          dropdownColor: scheme.surfaceContainerHigh,
          icon: Icon(Icons.expand_more_rounded,
              color: ThemeStyles.controlForeground(scheme), size: 20),
        ),
      ),
    );
  }

  String? _resolvedHintText() {
    if (hintText != null) return hintText;
    if (searchTypes == null || searchTypes!.isEmpty) return null;
    for (final option in searchTypes!) {
      if (option.value == selectedSearchType) {
        return option.hintText;
      }
    }
    return searchTypes!.first.hintText;
  }
}

class _SearchFilterBarState extends State<SearchFilterBar> {
  late TextEditingController _controller;
  final FocusNode _focusNode = FocusNode();

  @override
  void initState() {
    super.initState();
    _controller = widget.controller ?? TextEditingController();
  }

  @override
  void didUpdateWidget(covariant SearchFilterBar oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.controller != widget.controller) {
      final previousValue = _controller.value;
      if (oldWidget.controller == null) _controller.dispose();
      _controller =
          widget.controller ?? TextEditingController.fromValue(previousValue);
    }
  }

  @override
  void dispose() {
    _focusNode.dispose();
    if (widget.controller == null) _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<TextEditingValue>(
      valueListenable: _controller,
      builder: (context, value, child) =>
          widget._build(context, _controller, _focusNode),
    );
  }
}

class DateRangeFilter extends StatelessWidget {
  const DateRangeFilter({
    super.key,
    required this.onChanged,
    this.startDate,
    this.endDate,
    this.textBuilder,
    this.placeholder = '选择日期范围',
    this.tooltip = '按日期范围搜索',
    this.clearTooltip = '清除日期范围',
    this.helpText = '选择日期范围',
    this.firstDate,
    this.lastDate,
  });

  final DateTime? startDate;
  final DateTime? endDate;
  final DateRangeTextBuilder? textBuilder;
  final String placeholder;
  final String tooltip;
  final String clearTooltip;
  final String helpText;
  final DateTime? firstDate;
  final DateTime? lastDate;
  final ValueChanged<DateTimeRange?> onChanged;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final hasRange = startDate != null && endDate != null;

    return Row(
      children: [
        Expanded(
          child: Tooltip(
            message: tooltip,
            child: OutlinedButton.icon(
              icon: const Icon(Icons.date_range_rounded, size: 20),
              style: OutlinedButton.styleFrom(
                alignment: Alignment.centerLeft,
                minimumSize: const Size.fromHeight(48),
                padding:
                    const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
              ),
              label: Text(
                hasRange
                    ? textBuilder?.call(startDate!, endDate!) ??
                        _defaultDateRangeText(startDate!, endDate!)
                    : placeholder,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: theme.textTheme.bodyMedium?.copyWith(
                  color: hasRange
                      ? theme.colorScheme.onSurface
                      : theme.colorScheme.onSurfaceVariant,
                ),
              ),
              onPressed: () async {
                final picked = await showDateRangePicker(
                  context: context,
                  firstDate: firstDate ?? DateTime(2000),
                  lastDate: lastDate ?? DateTime.now(),
                  initialDateRange: hasRange
                      ? DateTimeRange(start: startDate!, end: endDate!)
                      : null,
                  locale: const Locale('zh', 'CN'),
                  helpText: helpText,
                  cancelText: '取消',
                  confirmText: '确定',
                  fieldStartHintText: '开始日期',
                  fieldEndHintText: '结束日期',
                  builder: (context, child) =>
                      Theme(data: theme, child: child!),
                );
                if (picked != null && context.mounted) {
                  onChanged(picked);
                }
              },
            ),
          ),
        ),
        if (hasRange) ...[
          const SizedBox(width: 8),
          IconButton(
            icon: Icon(
              Icons.clear,
              color: theme.colorScheme.onSurfaceVariant,
            ),
            tooltip: clearTooltip,
            onPressed: () => onChanged(null),
          ),
        ],
      ],
    );
  }
}

class _SearchAutocompleteField extends StatelessWidget {
  const _SearchAutocompleteField({
    required this.controller,
    required this.focusNode,
    required this.enabled,
    required this.hintText,
    required this.showClearForDateRange,
    required this.suggestions,
    required this.inputBorderRadius,
    required this.inputBorderless,
    required this.onChanged,
    required this.onSubmitted,
    required this.onSelected,
    required this.onClear,
    this.fillColor,
  });

  final TextEditingController controller;
  final FocusNode focusNode;
  final bool enabled;
  final String? hintText;
  final bool showClearForDateRange;
  final SearchSuggestionsBuilder? suggestions;
  final double inputBorderRadius;
  final bool inputBorderless;
  final Color? fillColor;
  final ValueChanged<String> onChanged;
  final ValueChanged<String> onSubmitted;
  final ValueChanged<String> onSelected;
  final VoidCallback onClear;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final dark = theme.brightness == Brightness.dark;
    var selectedOnSubmit = false;

    return Autocomplete<String>(
      textEditingController: controller,
      focusNode: focusNode,
      optionsBuilder: (textEditingValue) async {
        if (!enabled || textEditingValue.text.isEmpty || suggestions == null) {
          return const Iterable<String>.empty();
        }
        return await suggestions!(textEditingValue.text);
      },
      onSelected: (selection) {
        selectedOnSubmit = true;
        onSelected(selection);
      },
      fieldViewBuilder:
          (context, textController, focusNode, submitAutocomplete) {
        return ValueListenableBuilder<TextEditingValue>(
          valueListenable: textController,
          builder: (context, value, child) {
            return TextField(
              controller: textController,
              focusNode: focusNode,
              enabled: enabled,
              textInputAction: TextInputAction.search,
              style: TextStyle(color: theme.colorScheme.onSurface),
              decoration: InputDecoration(
                hintText: hintText,
                hintStyle: TextStyle(
                  color: theme.colorScheme.onSurfaceVariant,
                ),
                prefixIcon: Icon(
                  Icons.search,
                  color: ThemeStyles.controlForeground(theme.colorScheme),
                ),
                suffixIcon: value.text.isNotEmpty || showClearForDateRange
                    ? IconButton(
                        tooltip: '清除搜索',
                        icon: Icon(
                          Icons.clear,
                          color: theme.colorScheme.onSurfaceVariant,
                        ),
                        onPressed: onClear,
                      )
                    : null,
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(inputBorderRadius),
                  borderSide:
                      inputBorderless ? BorderSide.none : const BorderSide(),
                ),
                enabledBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(inputBorderRadius),
                  borderSide: inputBorderless
                      ? BorderSide.none
                      : BorderSide(color: theme.colorScheme.outline),
                ),
                focusedBorder: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(inputBorderRadius),
                  borderSide: BorderSide(
                    color: ThemeStyles.controlForeground(theme.colorScheme),
                    width: ThemeStyles.inputFocusedBorderWidth,
                  ),
                ),
                filled: true,
                fillColor: fillColor ??
                    theme.colorScheme.surfaceContainerHighest.withValues(
                      alpha: dark ? 0.22 : 0.52,
                    ),
                contentPadding: EdgeInsets.symmetric(
                  vertical: inputBorderless ? 14 : 12,
                  horizontal: 16,
                ),
              ),
              onChanged: (value) {
                onChanged(value);
              },
              onSubmitted: (value) {
                selectedOnSubmit = false;
                submitAutocomplete();
                if (!selectedOnSubmit) onSubmitted(value);
              },
            );
          },
        );
      },
    );
  }
}

import { useState } from 'react';

interface SearchState {
  type: string;
  text: string;
  submitted: boolean;
}

/** Keep editable controls separate from the conditions that own query results. */
export function useSubmittedSearch<T extends SearchState>(initial: T) {
  const [search, setSearch] = useState<T>(initial);
  const [appliedSearch, setAppliedSearch] = useState<T>(initial);

  const submit = (refetch: () => unknown) => {
    const next = { ...search, text: search.text.trim(), submitted: true };
    const unchanged = (Object.keys(next) as Array<keyof T>).every((key) => next[key] === appliedSearch[key]);
    if (unchanged) {
      void refetch();
    } else {
      setAppliedSearch(next);
    }
  };

  const clear = () => {
    const empty = { ...initial, submitted: true };
    setSearch(empty);
    setAppliedSearch(empty);
  };

  const changeType = (type: string) => {
    const empty = { ...initial, type, submitted: false };
    setSearch(empty);
  };

  return { search, setSearch, appliedSearch, submit, clear, changeType };
}

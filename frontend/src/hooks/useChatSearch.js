import { useCallback, useState } from 'react';
import { api } from '../api.js';

export function useChatSearch({ onError, onApiError }) {
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState(null);

  const resetSearchState = useCallback(() => {
    setSearchQuery('');
    setSearchResults(null);
  }, []);

  const handleSearch = useCallback(
    async (e) => {
      e.preventDefault();
      if (!searchQuery.trim()) {
        setSearchResults(null);
        return;
      }
      onError?.('');
      try {
        const res = await api.searchMessages(searchQuery.trim());
        setSearchResults(res);
      } catch (err) {
        onApiError?.(err);
      }
    },
    [searchQuery, onError, onApiError]
  );

  return {
    searchQuery,
    setSearchQuery,
    searchResults,
    setSearchResults,
    handleSearch,
    resetSearchState,
  };
}

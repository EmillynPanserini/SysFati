import { createContext, useContext } from 'react'
export const NewEntryContext = createContext<() => void>(() => {})
export const useNewEntry = () => useContext(NewEntryContext)

import React from 'react'
import { createRoot } from 'react-dom/client'
import { HashRouter } from 'react-router-dom'
import { ApiProvider } from './api'
import App from './App'
import Boundary from './Boundary'
import './style.css'

createRoot(document.getElementById('root')!).render(<React.StrictMode><Boundary><ApiProvider><HashRouter><App /></HashRouter></ApiProvider></Boundary></React.StrictMode>)

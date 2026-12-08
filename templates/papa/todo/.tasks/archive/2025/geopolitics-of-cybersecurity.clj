(letfn [(-render-video [module-number module-url video-number done?]
          {:content [:span [:a {:href module-url}
                            "Module " module-number] " - Video " video-number]
           :done? done?})
        (-render-assignment [module-number module-url [name date href] done?]
          {:content [:span [:a {:href module-url}
                            "Module " module-number]
                     "/"
                     [:a {:href href}
                      name]
                     (str " (Due: " date ")")]
           :done? done?})
        (-render-module [module-number module-url completed-videos todo-videos completed-assignments todo-assignments]
          (concat (map #(-render-video module-number module-url % true) completed-videos)
                  (map #(-render-video module-number module-url % false) todo-videos)
                  (map #(-render-assignment module-number module-url % true) completed-assignments)
                  (map #(-render-assignment module-number module-url % false) todo-assignments)))
        (module-1 []
          (-render-module
            1
            "https://gatech.instructure.com/courses/442358/pages/module-1-instructor-video-content?module_item_id=4505530"
            []
            []
            [["Assignment 1 - Perusall Readings"
              "February 2, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888008?module_item_id=4505534"]
             ["Group Project - Join a group"
              "February 2, 2025"
              "https://gatech.instructure.com/groups/460332"]
             ["Discussion 1 - Initial post"
              "January 18, 2025"
              "https://docs.google.com/document/d/1jIpXJOfysjIkS8WeP2FK1dFt_ihotMUmUobew8N4Dys/edit?usp=sharing"]
             ["Discussion 1 - Discuss with peers"
              "February 2, 2025"
              "https://gatech.instructure.com/courses/442358/discussion_topics/1953103?module_item_id=4505536"]
             ["Assignment 2 - Group Project, Part 1: Case Overview - Provide a set of comparisons and an outline"
              "January 28, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888010?module_item_id=4505538"]
             ["Assignment 2 - Group Project, Part 1: Case Overview"
              "February 2, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888010?module_item_id=4505538"]]
            []))
        (module-2 []
          (-render-module
            2
            "https://gatech.instructure.com/courses/442358/pages/module-2-instructor-video-content?module_item_id=4505552"
            []
            []
            [["Assignment 3 - Perusall Readings"
              "March 2, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888012?module_item_id=4505558"]
             ["Discussion 2 - Initial post"
              "February 20, 2025"
              "https://gatech.instructure.com/courses/442358/discussion_topics/1953101?module_item_id=4505556"]
             ["Discussion 2 - Discuss with peers"
              "March 2, 2025"
              "https://gatech.instructure.com/courses/442358/discussion_topics/1953101?module_item_id=4505556"]
             ["Assignment 4 - Group Project, Part 2: Bibliography and Timeline"
              "March 2, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888014?module_item_id=4505540"]]
            []))
        (module-3 []
          (-render-module
            3
            "https://gatech.instructure.com/courses/442358/pages/module-3-instructor-video-content?module_item_id=4505566"
            []
            []
            [["Discussion 3 - Initial post"
              "March 10, 2025"
              "https://gatech.instructure.com/courses/442358/discussion_topics/1953097?module_item_id=4505570"]
             ["Assignment 5 - Perusall Readings"
              "March 24, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888016?module_item_id=4505574"]
             ["Assignment 6 - Group Project, Part 3: Operational Effectiveness Presentation"
              "April 2, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888018?module_item_id=4505542"]
             ["Discussion 6 - Part 3: Operational Effectiveness Presentation Peer Feedback"
              "April 9, 2025"
              "https://gatech.instructure.com/courses/442358/discussion_topics/1953099?module_item_id=4505572"]]
            []))
        (module-4 []
          (-render-module
            4
            "https://gatech.instructure.com/courses/442358/pages/module-4-instructor-video-content?module_item_id=4505582"
            []
            []
            [["Discussion 5 - Initial post"
              "April 11, 2025"
              "https://gatech.instructure.com/courses/442358/discussion_topics/1953095?module_item_id=4505584"]
             ["Discussion 5 - Discussion"
              "April 22, 2025"
              "https://gatech.instructure.com/courses/442358/discussion_topics/1953095?module_item_id=4505584"]
             ["Assignment 7 - Perusall Readings"
              "April 22, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888020?module_item_id=4505588"]
             ["Assignment 8 - Group Project, Part 4: Analytical Report"
              "April 27, 2025"
              "https://gatech.instructure.com/courses/442358/assignments/1888022?module_item_id=4505544"]]
            []))]
  {:title "Geopolitics of Cybersecurity: Spring 2025"
   :tasks (concat (module-1)
                  (module-2)
                  (module-3)
                  (module-4))})
